package app.morphe.extension.music.patches;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

final class ManualQueue {
    private static final Set<String> HOSTS = Set.of("youtube.com", "www.youtube.com",
            "music.youtube.com", "m.youtube.com", "youtu.be");

    static String id(String input) {
        try {
            String text = input.trim();
            if (GlobalSongMappings.validId(text)) return text;
            URI uri = URI.create(text);
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (!HOSTS.contains(host) || uri.getUserInfo() != null || uri.getPort() != -1
                    || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) return null;
            String path = uri.getRawPath();
            String id = null;
            if (host.equals("youtu.be")) id = path.substring(1);
            else if (path.startsWith("/shorts/")) id = path.substring(8);
            else if (path.equals("/watch") && uri.getRawQuery() != null) {
                for (String field : uri.getRawQuery().split("&")) {
                    if (!field.startsWith("v=")) continue;
                    if (id != null) return null;
                    id = field.substring(2);
                }
            }
            return GlobalSongMappings.validId(id) ? id : null;
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    /** Resource key shared by live validation and confirmation. Null means a new valid target. */
    static String inputError(String id, String original) {
        if (id == null) return "morphe_music_replace_song_invalid_link";
        if (id.equals(original)) return "morphe_music_replace_song_same_original";
        return null;
    }

    static int index(Object[] items, Object item) {
        if (items == null || item == null) return -1;
        int found = -1;
        for (int i = 0; i < items.length; i++) {
            if (items[i] != item) continue;
            if (found >= 0) return -1;
            found = i;
        }
        return found;
    }

    static boolean replaced(Object[] before, Object[] after, int at, Object target) {
        if (before == null || after == null || at < 0 || at >= before.length
                || before.length != after.length) return false;
        for (int i = 0; i < before.length; i++)
            if (after[i] != (i == at ? target : before[i])) return false;
        return true;
    }

    static boolean inserted(Object[] before, Object[] after, int at) {
        if (before == null || after == null || at < 0 || at >= after.length
                || after.length != before.length + 1) return false;
        for (int i = 0; i < before.length; i++) {
            if (before[i] == after[at] || before[i] != after[i < at ? i : i + 1]) return false;
        }
        return true;
    }
}
