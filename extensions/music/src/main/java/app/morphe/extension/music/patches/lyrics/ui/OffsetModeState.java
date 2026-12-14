/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5076
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import androidx.annotation.Nullable;

/** Offset-ruler and SponsorBlock-recording modes of the lyrics panel. */
final class OffsetModeState {

    enum UiMode {
        IDLE,
        DRAGGING,
        RECORDING
    }

    record Ui(boolean showRuler, boolean showHint, boolean hideButtonRow) {
    }

    private boolean offsetAdjusting;
    private boolean buttonRowHiddenForOffset;
    private float offsetSwipeStartX;
    private int offsetSwipeStartMs;

    private boolean sbRecording;
    private long sbRecordStartMs;
    @Nullable
    private String sbRecordVideoId;

    void beginOffsetGesture(float startX, int startOffsetMs) {
        offsetAdjusting = true;
        offsetSwipeStartX = startX;
        offsetSwipeStartMs = startOffsetMs;
    }

    boolean isOffsetAdjusting() {
        return offsetAdjusting;
    }

    float offsetSwipeStartX() {
        return offsetSwipeStartX;
    }

    int offsetSwipeStartMs() {
        return offsetSwipeStartMs;
    }

    boolean finishOffsetAdjustment() {
        if (!offsetAdjusting) {
            return false;
        }
        offsetAdjusting = false;
        return true;
    }

    void cancelOffsetAdjustment() {
        offsetAdjusting = false;
    }

    boolean hideButtonRowForOffset() {
        if (buttonRowHiddenForOffset) {
            return false;
        }
        buttonRowHiddenForOffset = true;
        return true;
    }

    boolean restoreButtonRowAfterOffset() {
        if (!buttonRowHiddenForOffset) {
            return false;
        }
        buttonRowHiddenForOffset = false;
        return true;
    }

    boolean isButtonRowHiddenForOffset() {
        return buttonRowHiddenForOffset;
    }

    UiMode mode() {
        if (offsetAdjusting) {
            return UiMode.DRAGGING;
        }
        if (sbRecording) {
            return UiMode.RECORDING;
        }
        return UiMode.IDLE;
    }

    Ui ui(boolean hasTemporaryOffset) {
        return switch (mode()) {
            case DRAGGING -> new Ui(true, true, true);
            case RECORDING -> new Ui(true, false, false);
            case IDLE -> new Ui(hasTemporaryOffset, false, false);
        };
    }

    void startRecording(@Nullable String videoId, long startMs) {
        sbRecording = true;
        sbRecordVideoId = videoId;
        sbRecordStartMs = startMs;
    }

    boolean isRecording() {
        return sbRecording;
    }

    long recordingStartMs() {
        return sbRecordStartMs;
    }

    @Nullable
    Recording stopRecording() {
        if (!sbRecording) {
            return null;
        }
        final Recording result = new Recording(sbRecordVideoId, sbRecordStartMs);
        sbRecording = false;
        sbRecordVideoId = null;
        return result;
    }

    record Recording(@Nullable String videoId, long startMs) {
    }
}
