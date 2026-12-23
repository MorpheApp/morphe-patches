/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4213
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.AccessibilityActions;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.shared.VideoState;

/** The native sheet retains focus while the installed source or its presentation changes. */
final class CaptionSheetStatus extends LinearLayout {
    private final TextView label;
    private final Button retry;
    private final Switch toggle;
    @Nullable private CaptionSession.Retry admittedRetry;
    @Nullable private CaptionTracks.Controls displayed;
    private boolean hidden;
    private final AtomicBoolean pending = new AtomicBoolean();
    private final Runnable refresh = this::refresh;
    private final Runnable changed = () -> {
        if (pending.compareAndSet(false, true)) post(refresh);
    };
    private final Runnable layout = this::onPresentation;
    @Nullable private DualCaptionOverlay.Reading sampled;
    private final Consumer<VideoState> playback = ignored -> changed.run();

    @Nullable private DualCaptionOverlay.Reading pausedReading(@Nullable CaptionSession owner) {
        var current = displayed;
        if (current == null || owner == null || VideoState.getCurrent() != VideoState.PAUSED) return null;
        return DualCaptionOverlay.reading(current.request(), owner, VideoInformation.getVideoTime());
    }

    private void onPresentation() {
        if (displayed == null || pending.get()) return;
        var owner = CaptionTracks.actionSession(displayed.request());
        var current = owner == null ? null : owner.retainedAt(VideoInformation.getVideoTime());
        if (displayed.sample() != current) { changed.run(); return; }
        var paused = pausedReading(owner);
        if (!Objects.equals(sampled, paused) || CaptionPresentation.hiddenCompanion(displayed.request()) != hidden) changed.run();
    }

    CaptionSheetStatus(Context context, Switch toggle) {
        super(context);
        this.toggle = toggle;
        setOrientation(VERTICAL);
        setPaddingRelative(Dim.dp16, 0, Dim.dp20, Dim.dp(8));
        label = new TextView(context);
        ThemeUtils.setThemeTextStyle(label, android.R.attr.textAppearanceSmall, android.R.attr.textColorSecondary);
        addView(label);
        retry = new Button(context);
        retry.setMinHeight(Dim.dp48);
        retry.setOnClickListener(v -> {
            var current = displayed;
            if (current != null && CaptionTracks.retry(current)) admittedRetry = current.retry();
            else Utils.showToastShort(str("morphe_caption_retry_not_ready"));
            refresh();
        });
        addView(retry);
        // A paused caption is available on demand, without repeating it on screen or on every focus.
        toggle.setAccessibilityDelegate(new AccessibilityDelegate() {
            private static final int READ_PAUSED = AccessibilityActions.FIRST_ID;

            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (sampled != null) {
                    AccessibilityActions.add(info, READ_PAUSED, str("morphe_caption_read_paused"));
                }
            }

            @Override
            public boolean performAccessibilityAction(@NonNull View host, int action, @Nullable Bundle args) {
                if (action != READ_PAUSED) return super.performAccessibilityAction(host, action, args);
                var sample = displayed == null ? null : pausedReading(CaptionTracks.actionSession(displayed.request()));
                if (sample == null || !sample.equals(sampled)) {
                    refresh();
                    return false;
                }
                String first = sample.primary(), second = sample.secondary();
                host.announceForAccessibility(first.isEmpty() ? second : second.isEmpty() ? first
                        : str("morphe_caption_primary_rendition", first) + "\n"
                        + str("morphe_caption_companion_rendition", second));
                return true;
            }
        });
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        VideoState.getOnChange().addObserver(playback);
        CaptionTracks.observeControls(changed, true);
        CaptionPresentation.observe(layout, true);
        refresh();
    }

    @Override protected void onDetachedFromWindow() {
        VideoState.getOnChange().removeObserver(playback);
        CaptionTracks.observeControls(changed, false);
        CaptionPresentation.observe(layout, false);
        removeCallbacks(refresh);
        pending.set(false);
        displayed = null;
        admittedRetry = null;
        sampled = null;
        super.onDetachedFromWindow();
    }

    private void refresh() {
        pending.set(false);
        if (!isAttachedToWindow()) return;
        displayed = CaptionTracks.controls();
        toggle.setChecked(displayed.enabled());
        hidden = CaptionPresentation.hiddenCompanion(displayed.request());
        var owner = CaptionTracks.actionSession(displayed.request());
        var paused = pausedReading(owner);
        if (!Objects.equals(sampled, paused)) {
            sampled = paused;
            toggle.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        }
        render();
        if (admittedRetry != null) {
            var outcome = owner == null
                    ? CaptionSession.Recovery.RETIRED : owner.recovery(admittedRetry);
            if (outcome != CaptionSession.Recovery.PENDING) {
                admittedRetry = null;
                if (outcome == CaptionSession.Recovery.READY || outcome == CaptionSession.Recovery.FAILED)
                    announceForAccessibility(str(outcome == CaptionSession.Recovery.READY
                            ? "morphe_caption_retry_ready" : "morphe_caption_retry_failed"));
            }
        }
    }

    private void render() {
        if (displayed == null) return;
        String key = hidden ? "morphe_caption_companion_hidden_for_space" : switch (displayed.status()) {
            case WAITING_FOR_PLAYBACK -> "morphe_caption_resume_for_translation";
            case HELD -> "morphe_caption_companion_held";
            case PREPARING -> "morphe_caption_secondary_status_preparing";
            case SAME_LANGUAGE -> "morphe_caption_same_language";
            case UNAVAILABLE -> "morphe_caption_secondary_status_unavailable";
            case TEMPORARY_FAILURE -> "morphe_caption_secondary_status_retry";
            case NONE -> null;
        };

        String text = key == null ? "" : str(key);
        if (sampled != null && !sampled.primary().isEmpty() && displayed.sample() != null
                && displayed.sample().sourceFallback) {
            String fallback = str("morphe_caption_showing_original");
            text = text.isEmpty() ? fallback : fallback + "\n" + text;
        }
        label.setVisibility(text.isEmpty() ? GONE : VISIBLE);
        if (!TextUtils.equals(label.getText(), text)) label.setText(text);
        final boolean canRetry = displayed.retry() != null || displayed.upload() != null;
        if (canRetry) {
            retry.setText(str(displayed.upload() == null ? "morphe_caption_retry_action" : "morphe_caption_upload_retry"));
        }
        retry.setVisibility(canRetry ? VISIBLE : GONE);
        setVisibility(text.isEmpty() && !canRetry ? GONE : VISIBLE);
    }
}
