/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.CaptioningManager;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.concurrent.FutureTask;

import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.patches.BaseVideoInformation;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

/** Plays normalized NekoCap cues on the local watch player's media clock. UI thread only. */
final class NekoCapPlayback {
    private static final long CUE_TICK_MS = 50;
    // About 30 frames per second, for animated ASS styles.
    static final long ASS_TICK_MS = 33;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Runnable tick = NekoCapPlayback::tick;
    private static WeakReference<ViewGroup> host = new WeakReference<>(null);
    @Nullable private static Bounds bounds;
    @Nullable private static volatile Active active;
    @Nullable private static CaptionTextRow row;
    @Nullable private static NekoCapAssLayer assLayer;
    private static int lastCue = Integer.MIN_VALUE;

    record Session(String video, Object epoch, Object account) {}
    private record Active(Session session, NekoCap.Track track, @Nullable TimedCaptionCues cues,
                          @Nullable NekoCapAssLayer.Script ass) {}

    private NekoCapPlayback() {}

    static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isPatchIncluded();
    }

    static boolean isEnabled() {
        return CaptionsActive.captions() && isSupported() && Settings.COMMUNITY_CAPTIONS.get();
    }

    private static boolean isPatchIncluded() { return false; }

    @Nullable
    static Session session() { return current(null); }

    /** A recurring tick checks its installed receipt without allocating another session. */
    @Nullable
    private static Session current(@Nullable Session expected) {
        if (!isEnabled() || VideoInformation.isShortsPlayerInFront()) return null;
        Object epoch = VideoInformation.captionPlaybackEpoch();
        String video = VideoInformation.getLoadedVideoId();
        if (epoch != VideoInformation.captionPlaybackEpoch()) return null;
        Object account = AuthUtils.getAccountEpoch();
        if (expected == null) return BaseVideoInformation.isVideoId(video) ? new Session(video, epoch, account) : null;
        return expected.epoch == epoch && expected.account == account && expected.video.equals(video) ? expected : null;
    }

    static boolean owns(@Nullable Session session) {
        return session != null && current(session) != null;
    }

    static boolean isActive(Session session) {
        return currentTrack(session) != null;
    }

    @Nullable
    static NekoCap.Track currentTrack(@Nullable Session session) {
        Active current = active;
        return current != null && current.session.equals(session) && owns(session) ? current.track : null;
    }

    static void onNativeOff() {
        var session = session();
        if (session != null) NekoCap.disable(session);
    }

    /** A detached player has no tick. A queued retirement must never clear a later selection. */
    static void retire(@Nullable Session session) {
        Active previous = active;
        if (previous != null && previous.session.equals(session)) {
            Utils.runOnMainThread(() -> {
                if (active == previous) clear();
            });
        }
    }

    /** Commit against the same monitor as cancellation. Never perform view or native work under it. */
    static boolean enable(FutureTask<Void> task, Session session, NekoCap.Track track,
                          @Nullable TimedCaptionCues cues, @Nullable NekoCapAssLayer.Script ass) {
        Active previous;
        synchronized (NekoCap.class) {
            if (!NekoCap.finishLoad(task, session) || (ass == null && cues == null)) return false;
            previous = active;
            active = new Active(session, track, cues, ass);
        }
        release(previous);
        tick();
        NekoCap.changed();
        return true;
    }

    @Nullable
    static View currentPlayer() {
        View player = host.get();
        return player != null && player.isAttachedToWindow() && player.isShown() ? player : null;
    }

    /** Switch pictures only after the selected track has rendered. Keep authored gaps quiet. */
    static boolean presentsOver(ViewGroup viewport) {
        Active current = active;
        return current != null && bounds != null && (row != null || assLayer != null && assLayer.presented())
                && owns(current.session) && CaptionVideoGeometry.sharesPlayer(host.get(), viewport);
    }

    static void onPlayerLayout(View player) {
        if (!(player instanceof ViewGroup group) || !isEnabled() || VideoInformation.isShortsPlayerInFront()) return;
        // Ignore stale layout callbacks from a detached or hidden watch player.
        if (!group.isAttachedToWindow() || !group.isShown()) return;
        if (host.get() != group) {
            detachRow();
            host = new WeakReference<>(group);
        }
        if (active != null) {
            Bounds next = CaptionVideoGeometry.communityVideoBounds(group);
            if (!Objects.equals(bounds, next)) {
                if (bounds == null || next == null) CaptionVideoGeometry.requestCaptionLayout();
                bounds = next;
                if (bounds == null) hide();
                lastCue = Integer.MIN_VALUE;
            }
            tick();
        }
    }

    private static void clear() {
        Active previous = active;
        active = null;
        release(previous);
        if (previous != null) NekoCap.changed();
    }

    private static void release(@Nullable Active previous) {
        if (previous != null && previous.ass != null) Utils.runOnBackgroundThread(previous.ass::close);
        main.removeCallbacks(tick);
        detachRow();
    }

    private static void detachRow() {
        ViewGroup parent = host.get();
        if (row != null && parent != null) parent.getOverlay().remove(row);
        if (assLayer != null) {
            assLayer.release();
            if (parent != null) parent.getOverlay().remove(assLayer);
            assLayer = null;
        }
        if (row != null || bounds != null) CaptionVideoGeometry.requestCaptionLayout();
        row = null;
        bounds = null;
        lastCue = Integer.MIN_VALUE;
    }

    private static void tick() {
        main.removeCallbacks(tick);
        if (active == null) return;
        ViewGroup player = host.get();
        final boolean attached = player != null && player.isAttachedToWindow();
        // A hidden community layer keeps its track and follows the current clock on return.
        final boolean visible = attached && player.isShown() && !hiddenByPlayerType();
        // Validate the session after the native read. Playback may change while sampling.
        final long time = visible ? VideoInformation.localPlaybackTime() : -1;
        if (!owns(active.session) || PlayerType.getCurrent().isNoneHiddenOrSlidingMinimized()) {
            clear();
            return;
        }
        if (!attached) {
            detachRow();
            return; // A subsequent watch layout restarts sampling.
        }
        if (time < 0) {
            hide();
            lastCue = Integer.MIN_VALUE;
        } else {
            if (bounds == null) bounds = CaptionVideoGeometry.communityVideoBounds(player);
            if (bounds != null && active.ass != null) {
                drawAss(player, active.ass, time, bounds);
            } else if (bounds != null && active.cues != null) {
                final int cue = active.cues.cueAt(time);
                if (lastCue != cue) {
                    lastCue = cue;
                    if (cue < 0) {
                        if (row != null) row.setVisibility(View.GONE);
                    } else {
                        drawCue(player, active.cues.intervals.get(cue).text(), bounds);
                    }
                }
            }
        }
        main.postDelayed(tick, active.ass == null ? CUE_TICK_MS : ASS_TICK_MS);
    }

    /** This layer is not part of the YouTube caption overlay, so the same settings are applied here. */
    private static boolean hiddenByPlayerType() {
        PlayerType type = PlayerType.getCurrent();
        if (type == PlayerType.WATCH_WHILE_MINIMIZED) return !CaptionsInPipPatch.showInMiniplayer();
        if (type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN
                && Settings.HIDE_CAPTIONS_ON_FULLSCREEN_DRAG.get()) return true;
        return !Settings.CAPTIONS_IN_PIP.get() && CaptionVideoGeometry.isCaptionPictureInPicture();
    }

    private static void hide() {
        if (row != null) row.setVisibility(View.GONE);
        if (assLayer != null && assLayer.getVisibility() != View.GONE) {
            assLayer.discardFrame();
            assLayer.setVisibility(View.GONE);
        }
    }

    static boolean canPublish(NekoCapAssLayer layer) {
        return layer == assLayer && active != null && owns(active.session)
                && currentPlayer() != null && !hiddenByPlayerType();
    }

    static void onAssUnavailable(NekoCapAssLayer layer) {
        if (assLayer != layer || active == null || active.ass == null) return;
        clear();
        Utils.showToastShort(StringRef.str("morphe_community_captions_error"));
        NekoCap.trace("ass-render-stopped");
    }

    private static void drawAss(ViewGroup player, NekoCapAssLayer.Script script, long time, Bounds video) {
        if (assLayer == null) {
            assLayer = new NekoCapAssLayer(player.getContext(), script);
            player.getOverlay().add(assLayer);
        }
        int left = Math.round(video.left()), top = Math.round(video.top());
        int right = Math.round(video.right()), bottom = Math.round(video.bottom());
        if (assLayer.getLeft() != left || assLayer.getTop() != top
                || assLayer.getRight() != right || assLayer.getBottom() != bottom) {
            assLayer.layout(left, top, right, bottom);
        }
        assLayer.setVisibility(View.VISIBLE);
        var storage = CaptionVideoGeometry.formats.videoSize();
        assLayer.sample(time, right - left, bottom - top, storage == null ? 0 : storage.width(),
                storage == null ? 0 : storage.height());
    }

    /** The next existing sample repaints the active cue even when media time is paused. */
    static void invalidateAppearance() { lastCue = Integer.MIN_VALUE; }

    private static void drawCue(ViewGroup player, String text, Bounds video) {
        Context context = player.getContext();
        var appearance = CaptionProfiles.communitySingle();
        var paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        var manager = CaptionsActive.morpheStyle() ? null : context.getSystemService(CaptioningManager.class);
        var style = manager == null ? null : manager.getUserStyle();
        var metrics = context.getResources().getDisplayMetrics();
        paint.setTypeface(style == null ? CaptionBaseStyle.typeface() : style.getTypeface());
        paint.setTextSize(manager == null
                ? CaptionBaseStyle.fontPixels(metrics, video.width(), video.height(), SeekBarPreference.clampToRange(Settings.CAPTION_SCALE))
                : CaptionBaseStyle.androidFontPixels(metrics, manager.getFontScale()));
        boolean automatic = Settings.automaticCaptionWidth(false, Settings.CAPTION_WIDTH_MODE.get());
        int percentage = automatic ? 100 : SeekBarPreference.clampToRange(Settings.CAPTION_WIDTH);
        int cap = Math.max(1, video.pixelWidth() * percentage / 100);
        if (row == null) {
            row = new CaptionTextRow(context, true);
            row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            player.getOverlay().add(row);
            CaptionVideoGeometry.requestCaptionLayout();
            NekoCap.trace("overlay-drawing");
        }
        row.configure(text, paint, appearance, style,
                appearance.lineColor(style == null ? CaptionBaseStyle.backgroundColor() : style.backgroundColor), true);
        row.setBackgroundColor(appearance.windowColor(
                style == null ? CaptionBaseStyle.windowColor() : style.windowColor));
        row.setAutomaticWidth(automatic);
        int width = automatic ? row.automaticBoxWidth(cap) : cap;
        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = row.getMeasuredHeight();
        final int left = CaptionViewportPolicy.centeredWindowLeft(video, (int) video.left(), width);
        final int safeTop = (int) video.top(), safeBottom = (int) video.bottom();
        int top = Math.max(safeTop, safeBottom - Math.round(video.height() * .074f) - height);
        int position = SeekBarPreference.clampToRange(Settings.CAPTION_POSITION);
        top += Math.round(CaptionViewportPolicy.positionOffset(position, top, top + height, safeTop, safeBottom));
        row.layout(left, top, left + width, top + height);
        row.setClipBounds(height > safeBottom - top ? new Rect(0, 0, width, safeBottom - top) : null);
        row.setVisibility(View.VISIBLE);
    }
}
