package app.morphe.extension.youtube.patches;

import java.util.LinkedHashMap;

/**
 * Player responses arrive for feed previews and queued videos as well as the regular player.
 * Keep their encoded aspect ratios associated with their video IDs.
 */
final class MiniplayerVideoAspectRatio {
    static final float DEFAULT_RATIO = 16f / 9f;
    private static final int MAX_ENTRIES = 128;
    private final LinkedHashMap<String, Float> ratios = new LinkedHashMap<>(16, 0.75f, true);

    synchronized void put(String videoId, int width, int height) {
        if (videoId == null || videoId.isEmpty() || width <= 16 || height <= 16
                || width > 8192 || height > 8192) return;
        ratios.put(videoId, (float) width / height);
        if (ratios.size() > MAX_ENTRIES) {
            ratios.remove(ratios.keySet().iterator().next());
        }
    }

    synchronized float get(String videoId) {
        Float ratio = ratios.get(videoId);
        return ratio == null ? DEFAULT_RATIO : ratio;
    }
}
