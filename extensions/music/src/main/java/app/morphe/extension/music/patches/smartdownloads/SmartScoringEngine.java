/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import java.util.concurrent.TimeUnit;

/**
 * Deterministic on-device recommendation and retention scoring engine (0 to 100).
 */
public final class SmartScoringEngine {

    private static final double MAX_SCORE = 100.0;
    private static final double WEIGHT_FREQUENCY = 0.35;
    private static final double WEIGHT_RECENCY = 0.30;
    private static final double WEIGHT_LIKE = 0.20;
    private static final double WEIGHT_CONSISTENCY = 0.15;

    private static final double FREQUENCY_STEP = 12.5;
    private static final double RECENCY_DECAY_DAYS = 10.0;
    private static final double DEFAULT_UNKNOWN_AGE_DAYS = 30.0;
    private static final double CONSISTENCY_STEP = 20.0;

    private static final double HIGH_SCORE_THRESHOLD = 70.0;
    private static final double MEDIUM_SCORE_THRESHOLD = 45.0;
    private static final int HIGH_CONSISTENCY_DAYS = 3;

    private static final double RETENTION_LIKE_BONUS = 35.0;
    private static final double RETENTION_PLAY_STEP = 2.5;
    private static final double RETENTION_PLAY_CAP = 25.0;
    private static final double SCORE_ROUND_SCALE = 10.0;

    private SmartScoringEngine() {
    }

    public static double computeRecommendationScore(SmartDownloadTrack track, final long nowMs) {
        final double frequencyScore = Math.min(MAX_SCORE, track.playCount * FREQUENCY_STEP);

        final double daysSinceLastPlay = track.lastPlayedMs > 0L
                ? Math.max(0.0, (nowMs - track.lastPlayedMs) / (double) TimeUnit.DAYS.toMillis(1L))
                : DEFAULT_UNKNOWN_AGE_DAYS;
        final double recencyScore = MAX_SCORE * Math.exp(-daysSinceLastPlay / RECENCY_DECAY_DAYS);

        final double likeScore = track.isLiked ? MAX_SCORE : 0.0;
        final double consistencyScore = Math.min(MAX_SCORE, Math.max(0, track.activeDayCount) * CONSISTENCY_STEP);

        final double total = (frequencyScore * WEIGHT_FREQUENCY)
                + (recencyScore * WEIGHT_RECENCY)
                + (likeScore * WEIGHT_LIKE)
                + (consistencyScore * WEIGHT_CONSISTENCY);

        final double clamped = Math.max(0.0, Math.min(MAX_SCORE, total));
        return Math.round(clamped * SCORE_ROUND_SCALE) / SCORE_ROUND_SCALE;
    }

    public static int computePriority(SmartDownloadTrack track, final boolean explicitUserRequest, final int playThreshold) {
        if (explicitUserRequest) {
            return SmartDownloadTrack.PRIORITY_CRITICAL;
        }
        if (track.recommendationScore >= HIGH_SCORE_THRESHOLD
                || (track.isLiked && track.playCount >= playThreshold)
                || track.activeDayCount >= HIGH_CONSISTENCY_DAYS) {
            return SmartDownloadTrack.PRIORITY_HIGH;
        }
        if (track.recommendationScore >= MEDIUM_SCORE_THRESHOLD) {
            return SmartDownloadTrack.PRIORITY_MEDIUM;
        }
        return SmartDownloadTrack.PRIORITY_NORMAL;
    }

    public static double computeRetentionScore(SmartDownloadTrack track, final long nowMs) {
        if (track.isEvictionProtected()) {
            return Double.MAX_VALUE;
        }
        final double rec = computeRecommendationScore(track, nowMs);
        final double likeBonus = track.isLiked ? RETENTION_LIKE_BONUS : 0.0;
        final double playBonus = Math.min(RETENTION_PLAY_CAP, track.playCount * RETENTION_PLAY_STEP);
        return rec + likeBonus + playBonus;
    }
}
