package app.morphe.extension.music.patches.smartdownloads;

import androidx.annotation.NonNull;

import java.util.concurrent.TimeUnit;

public final class SmartScoringEngine {

    private SmartScoringEngine() {
    }

    public static double computeRecommendationScore(@NonNull SmartDownloadTrack track, long nowMs) {
        double frequencyScore = Math.min(100.0, track.playCount * 12.5);

        double daysSinceLastPlay = track.lastPlayedMs > 0
                ? Math.max(0.0, (nowMs - track.lastPlayedMs) / (double) TimeUnit.DAYS.toMillis(1))
                : 30.0;
        double recencyScore = 100.0 * Math.exp(-daysSinceLastPlay / 10.0);

        double likeScore = track.isLiked ? 100.0 : 0.0;

        double consistencyScore = Math.min(100.0, Math.max(0, track.activeDayCount) * 20.0);

        double total = (frequencyScore * 0.35)
                + (recencyScore * 0.30)
                + (likeScore * 0.20)
                + (consistencyScore * 0.15);

        return Math.round(Math.max(0.0, Math.min(100.0, total)) * 10.0) / 10.0;
    }

    public static int computePriority(@NonNull SmartDownloadTrack track, boolean explicitUserRequest, int playThreshold) {
        if (explicitUserRequest) {
            return SmartDownloadTrack.PRIORITY_CRITICAL;
        }
        if (track.recommendationScore >= 70.0
                || (track.isLiked && track.playCount >= playThreshold)
                || track.activeDayCount >= 3) {
            return SmartDownloadTrack.PRIORITY_HIGH;
        }
        if (track.recommendationScore >= 45.0) {
            return SmartDownloadTrack.PRIORITY_MEDIUM;
        }
        return SmartDownloadTrack.PRIORITY_NORMAL;
    }

    public static double computeRetentionScore(@NonNull SmartDownloadTrack track, long nowMs) {
        if (track.isEvictionProtected()) {
            return Double.MAX_VALUE;
        }
        double rec = computeRecommendationScore(track, nowMs);
        double likeBonus = track.isLiked ? 35.0 : 0.0;
        double playBonus = Math.min(25.0, track.playCount * 2.5);
        return rec + likeBonus + playBonus;
    }
}
