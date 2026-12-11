package app.morphe.extension.music.patches;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Direct device-local choices. Native playlist occurrence identities remain separate. */
final class GlobalSongMappings {
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private final Map<String, String> choices = new HashMap<>();

    static boolean validId(String id) {
        return id != null && VIDEO_ID.matcher(id).matches();
    }

    static boolean validPair(String source, String target) {
        return validId(source) && validId(target) && !source.equals(target);
    }

    void load(Map<String, ?> saved) {
        choices.clear();
        for (var item : saved.entrySet()) {
            if (item.getValue() instanceof String target && validPair(item.getKey(), target))
                choices.put(item.getKey(), target);
        }
    }

    String get(String source) { return choices.get(source); }
    boolean isEmpty() { return choices.isEmpty(); }
    boolean put(String source, String target) {
        if (!validPair(source, target)) return false;
        choices.put(source, target);
        return true;
    }
    void remove(String source) { choices.remove(source); }
    void clear() { choices.clear(); }
}
