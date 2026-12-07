/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.content.Context;
import android.graphics.Color;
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

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

/** Plays normalized NekoCap cues on the local watch player's media clock. UI thread only. */
final class NekoCapPlayback {
    private static final long CUE_TICK_MS = 50;
    // About 30 frames per second, for animated ASS styles.
    private static final long ASS_TICK_MS = 33;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Runnable tick = NekoCapPlayback::tick;
    private static WeakReference<ViewGroup> host = new WeakReference<>(null);
    private static Bounds bounds;
    private static Active active;
    private static DualCaptionOverlay.Part row;
    private static NekoCapAssLayer assLayer;
    private static int lastCue = Integer.MIN_VALUE;

    record Session(String video, Object epoch, Object account) {}
    private record Active(Session session, NekoCap.Track track, @Nullable TimedCaptionCues.Timeline cues,
                          @Nullable NekoCapAssLayer.Script ass) {}

    private NekoCapPlayback() {}

    static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isPatchIncluded();
    }

    private static boolean isPatchIncluded() { return false; }

    @Nullable
    static Session session() {
        if (!isSupported() || !Settings.COMMUNITY_CAPTIONS.get() || VideoInformation.isShortsPlayerInFront()) return null;
        Object epoch = VideoInformation.captionPlaybackEpoch();
        String video = VideoInformation.getLoadedVideoId();
        return video.isEmpty() || epoch != VideoInformation.captionPlaybackEpoch() ? null
                : new Session(video, epoch, AuthUtils.getAccountEpoch());
    }

    static boolean owns(@Nullable Session session) {
        return session != null && session.equals(session());
    }

    static boolean isActive(Session session) {
        return active != null && active.session.equals(session) && owns(session);
    }

    @Nullable
    static NekoCap.Track currentTrack(@Nullable Session session) {
        return session != null && isActive(session) ? active.track : null;
    }

    static void onNativeOff() {
        var session = session();
        if (session != null) Utils.runOnMainThreadNowOrLater(() -> disable(session));
    }

    static boolean enable(Session session, NekoCap.Track track, @Nullable TimedCaptionCues.Timeline cues,
                          @Nullable NekoCapAssLayer.Script ass) {
        if (!owns(session) || (ass == null && (cues == null || cues.starts().isEmpty()))) {
            if (ass != null) Utils.runOnBackgroundThread(ass::close);
            return false;
        }
        clear();
        active = new Active(session, track, cues, ass);
        lastCue = Integer.MIN_VALUE;
        tick();
        CaptionMenu.refreshCommunityRow();
        return true;
    }

    static void disable(Session session) {
        if (isActive(session)) clear();
    }

    @Nullable
    static View currentPlayer() {
        View player = host.get();
        return player != null && player.isAttachedToWindow() && player.isShown() ? player : null;
    }

    static void onPlayerLayout(View player) {
        if (!(player instanceof ViewGroup group) || !isSupported()
                || !Settings.COMMUNITY_CAPTIONS.get() || VideoInformation.isShortsPlayerInFront()) return;
        // Ignore stale layout callbacks from a detached or hidden watch player.
        if (!group.isAttachedToWindow() || !group.isShown()) return;
        if (host.get() != group) {
            detachRow();
            host = new WeakReference<>(group);
        }
        if (active != null) {
            Bounds next = CaptionViewportPatch.communityVideoBounds(group);
            if (!Objects.equals(bounds, next)) {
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
        if (previous != null && previous.ass != null) Utils.runOnBackgroundThread(previous.ass::close);
        bounds = null;
        main.removeCallbacks(tick);
        detachRow();
        if (previous != null) CaptionMenu.refreshCommunityRow();
    }

    private static void detachRow() {
        ViewGroup parent = host.get();
        if (row != null && parent != null) parent.getOverlay().remove(row);
        if (assLayer != null) {
            assLayer.release();
            if (parent != null) parent.getOverlay().remove(assLayer);
            assLayer = null;
        }
        row = null;
        bounds = null;
        lastCue = Integer.MIN_VALUE;
    }

    private static void tick() {
        main.removeCallbacks(tick);
        if (active == null) return;
        if (!owns(active.session) || PlayerType.getCurrent().isNoneHiddenOrSlidingMinimized()) {
            clear();
            return;
        }
        ViewGroup player = host.get();
        if (player == null || !player.isAttachedToWindow()) {
            detachRow();
            return; // A subsequent watch layout restarts sampling.
        }
        if (!player.isShown()) {
            hide();
            lastCue = Integer.MIN_VALUE;
        } else {
            if (bounds == null) bounds = CaptionViewportPatch.communityVideoBounds(player);
            long time = VideoInformation.localPlaybackTime();
            if (bounds != null && active.ass != null) {
                drawAss(player, active.ass, time, bounds);
            } else if (bounds != null && active.cues != null) {
                int cue = cueAt(active.cues, time);
                if (lastCue != cue) {
                    lastCue = cue;
                    if (cue < 0) {
                        if (row != null) row.setVisibility(View.GONE);
                    } else {
                        drawCue(player, active.cues.text().get(cue), bounds);
                    }
                }
            }
        }
        main.postDelayed(tick, active.ass == null ? CUE_TICK_MS : ASS_TICK_MS);
    }

    private static void hide() {
        if (row != null) row.setVisibility(View.GONE);
        if (assLayer != null) assLayer.setVisibility(View.GONE);
    }

    static void onAssUnavailable(NekoCapAssLayer layer) {
        if (assLayer != layer || active == null || active.ass == null) return;
        clear();
        NekoCap.trace("ass-native-unavailable");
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
        var storage = CaptionViewportPatch.communityVideoSize();
        assLayer.sample(time, right - left, bottom - top, storage == null ? 0 : storage.width(),
                storage == null ? 0 : storage.height());
    }

    static int cueAt(TimedCaptionCues.Timeline cues, long millis) {
        int low = 0;
        int high = cues.starts().size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (cues.starts().get(mid) <= millis) low = mid + 1;
            else high = mid;
        }
        int index = low - 1;
        return index >= 0 && millis < cues.ends().get(index) ? index : -1;
    }

    private static void drawCue(ViewGroup player, String text, Bounds video) {
        Context context = player.getContext();
        CaptioningManager manager = (CaptioningManager) context.getSystemService(Context.CAPTIONING_SERVICE);
        if (manager == null) return;
        boolean accessibility = manager.isEnabled();
        var style = manager.getUserStyle();
        var appearance = CaptionAppearanceStyle.communitySingle().accessible(context);
        var paint = new TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(style.getTypeface());
        float scale = SeekBarPreference.clampToRange(Settings.CAPTION_SCALE) / 100f;
        paint.setTextSize(Math.max(1f, video.height() * .048f * scale * (accessibility ? manager.getFontScale() : 1f)));
        boolean automatic = Settings.automaticCaptionWidth(false, Settings.CAPTION_WIDTH_MODE.get());
        int percentage = automatic ? 100 : SeekBarPreference.clampToRange(Settings.CAPTION_WIDTH);
        int cap = Math.max(1, video.pixelWidth() * percentage / 100);
        if (row == null) {
            row = new DualCaptionOverlay.Part(context, true);
            row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            player.getOverlay().add(row);
            NekoCap.trace("overlay-drawing");
        }
        row.configure(text, paint, style, appearance, appearance.overlayLineColor(context, style.backgroundColor),
                true, false);
        row.setBackgroundColor(appearance.overlayWindowColor(context,
                accessibility && style.hasWindowColor() ? style.windowColor : Color.TRANSPARENT));
        row.setAutomaticWidth(automatic);
        int width = automatic ? row.automaticBoxWidth(cap) : cap;
        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = row.getMeasuredHeight();
        int left = Math.round(video.left() + (video.width() - width) / 2f);
        int safeTop = Math.round(video.top());
        int safeBottom = Math.round(video.bottom());
        int top = Math.max(safeTop, safeBottom - Math.round(video.height() * .074f) - height);
        int position = SeekBarPreference.clampToRange(Settings.CAPTION_POSITION);
        top += Math.round(CaptionViewportPolicy.positionOffset(position, top, top + height, safeTop, safeBottom));
        row.layout(left, top, left + width, top + height);
        row.setVisibility(View.VISIBLE);
    }
}
