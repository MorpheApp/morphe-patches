/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6750
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Saved caption visibility and bilingual caption choices of channels.
 * Channels without a saved choice use the automatic settings.
 */
public final class CaptionChannelMemory {
    public enum Choice {
        /** Captions on or off. Only valid for the automatic captions mode it was saved in. */
        VISIBILITY,
        /** The Bilingual captions switch. */
        BILINGUAL
    }

    record ChannelMemory(@Nullable Boolean visibility, @Nullable Boolean bilingual) {
        static final ChannelMemory EMPTY = new ChannelMemory(null, null);

        @Nullable
        Boolean get(Choice choice) {
            return choice == Choice.VISIBILITY ? visibility : bilingual;
        }

        ChannelMemory with(Choice choice, @Nullable Boolean value) {
            return choice == Choice.VISIBILITY
                    ? new ChannelMemory(value, bilingual)
                    : new ChannelMemory(visibility, value);
        }

        boolean isEmpty() {
            return visibility == null && bilingual == null;
        }
    }

    /**
     * @param style Automatic captions mode the visibility choices were saved in.
     */
    record Stored(@Nullable String style, Map<String, ChannelMemory> channels) {}

    /** Least recently updated channels are removed first. */
    static final int MAX_CHANNELS = 200;

    private static final String KEY_STYLE = "style";
    private static final String KEY_CHANNELS = "channels";
    private static final String KEY_ID = "id";
    private static final String KEY_VISIBILITY = "visibility";
    private static final String KEY_BILINGUAL = "bilingual";

    @Nullable
    private static String cachedJson;
    @Nullable
    private static String cachedStyle;
    private static Map<String, ChannelMemory> cached = Collections.emptyMap();

    private CaptionChannelMemory() {}

    static boolean isVisibilityMemoryEnabled() {
        return Settings.CAPTION_CHANNEL_MEMORY.get();
    }

    static boolean isBilingualMemoryEnabled() {
        return Settings.BILINGUAL_CAPTION_CHANNEL_MEMORY.get();
    }

    /**
     * Saved choices apply only to the regular video in front, because the channel ID belongs to it.
     */
    static boolean isBilingualEnabledForVideo(@Nullable String videoId) {
        boolean fallback = Settings.DUAL_CAPTIONS_ENABLED.get();
        if (!isBilingualMemoryEnabled() || VideoInformation.isShortsPlayerInFront()
                || videoId == null || !videoId.equals(VideoInformation.getVideoId())) {
            return fallback;
        }
        Boolean saved = get(Choice.BILINGUAL, VideoInformation.getChannelId());
        return saved != null ? saved : fallback;
    }

    /**
     * Bilingual switch of the video in front, so the settings agree with the player.
     */
    public static boolean isBilingualEnabledForCurrentChannel() {
        return isBilingualEnabledForVideo(VideoInformation.getVideoId());
    }

    @Nullable
    static synchronized Boolean get(Choice choice, @Nullable String channelId) {
        if (channelId == null || channelId.isEmpty()) return null;
        ChannelMemory memory = channels().get(channelId);
        return memory == null ? null : memory.get(choice);
    }

    public static boolean hasChoice(Choice choice, @Nullable String channelId) {
        return get(choice, channelId) != null;
    }

    public static synchronized boolean hasChoices(Choice choice) {
        for (ChannelMemory memory : channels().values()) {
            if (memory.get(choice) != null) return true;
        }
        return false;
    }

    /**
     * @return If the choice was saved. Fails if the channel is not known.
     */
    static synchronized boolean set(Choice choice, @Nullable String channelId, boolean enabled) {
        if (channelId == null || channelId.isEmpty()) return false;
        update(with(channels(), channelId, choice, enabled));
        return true;
    }

    /**
     * Forget the choice of one channel, so it follows the automatic settings again.
     */
    public static synchronized void clear(Choice choice, @Nullable String channelId) {
        if (channelId == null || channelId.isEmpty()) return;
        update(with(channels(), channelId, choice, null));
    }

    /**
     * Forget the choice of all channels.
     */
    public static synchronized void clear(Choice choice) {
        update(without(channels(), choice));
    }

    private static void update(Map<String, ChannelMemory> updated) {
        if (updated != cached) save(updated);
    }

    /**
     * Sets or removes a choice. A changed channel becomes the most recently updated one.
     *
     * @return The same map if nothing changed.
     */
    static Map<String, ChannelMemory> with(Map<String, ChannelMemory> current, String channelId,
                                           Choice choice, @Nullable Boolean value) {
        ChannelMemory previous = current.get(channelId);
        if (previous == null) previous = ChannelMemory.EMPTY;
        ChannelMemory next = previous.with(choice, value);
        if (next.equals(previous)) return current;

        Map<String, ChannelMemory> updated = new LinkedHashMap<>(current);
        updated.remove(channelId);
        if (!next.isEmpty()) updated.put(channelId, next);
        return capped(updated);
    }

    /**
     * @return The same map if no channel has the choice.
     */
    static Map<String, ChannelMemory> without(Map<String, ChannelMemory> current, Choice choice) {
        Map<String, ChannelMemory> updated = new LinkedHashMap<>();
        boolean changed = false;
        for (Map.Entry<String, ChannelMemory> entry : current.entrySet()) {
            ChannelMemory memory = entry.getValue();
            if (memory.get(choice) != null) {
                changed = true;
                memory = memory.with(choice, null);
            }
            if (!memory.isEmpty()) updated.put(entry.getKey(), memory);
        }
        return changed ? updated : current;
    }

    private static Map<String, ChannelMemory> capped(Map<String, ChannelMemory> memory) {
        var iterator = memory.keySet().iterator();
        while (memory.size() > MAX_CHANNELS) {
            iterator.next();
            iterator.remove();
        }
        return memory;
    }

    private static Map<String, ChannelMemory> channels() {
        String json = Settings.CAPTION_CHANNEL_MEMORY_DATA.get();
        if (!json.equals(cachedJson)) {
            Stored stored = parse(json);
            cachedJson = json;
            cachedStyle = stored.style();
            cached = Collections.unmodifiableMap(stored.channels());
        }

        // Saved visibility choices override the automatic captions mode they were made in.
        // Forget them when the mode changes, including when settings are imported.
        String style = Settings.AUTO_CAPTIONS_STYLE.get().name();
        if (!style.equals(cachedStyle)) {
            cachedStyle = style;
            update(without(cached, Choice.VISIBILITY));
        }
        return cached;
    }

    private static void save(Map<String, ChannelMemory> memory) {
        String json = encode(new Stored(cachedStyle, memory));
        cachedJson = json;
        cached = Collections.unmodifiableMap(memory);
        Settings.CAPTION_CHANNEL_MEMORY_DATA.save(json);
    }

    static Stored parse(String json) {
        Map<String, ChannelMemory> channels = new LinkedHashMap<>();
        if (json.isEmpty()) return new Stored(null, channels);
        try {
            // Data saved before the style was stored is a bare array of channels.
            // Its visibility choices have no style, so they are forgotten on load
            // (see channels()), while bilingual choices carry over.
            JSONObject root = json.trim().startsWith("[") ? null : new JSONObject(json);
            JSONArray array = root == null ? new JSONArray(json) : root.getJSONArray(KEY_CHANNELS);
            for (int i = 0, length = array.length(); i < length; i++) {
                JSONObject entry = array.optJSONObject(i);
                if (entry == null) continue;
                ChannelMemory memory = new ChannelMemory(
                        choice(entry, KEY_VISIBILITY), choice(entry, KEY_BILINGUAL));
                String id = entry.optString(KEY_ID);
                if (!id.isEmpty() && !memory.isEmpty()) channels.put(id, memory);
            }
            String style = root == null ? null : root.optString(KEY_STYLE, null);
            return new Stored(style, capped(channels));
        } catch (JSONException ex) {
            // Malformed data cannot address a channel. Ignore it instead of
            // reporting an exception on every start until the next save.
            Logger.printInfo(() -> "Could not parse caption channel memory", ex);
            return new Stored(null, new LinkedHashMap<>());
        }
    }

    @Nullable
    private static Boolean choice(JSONObject entry, String key) {
        Object value = entry.opt(key);
        return value instanceof Boolean choice ? choice : null;
    }

    static String encode(Stored stored) {
        if (stored.channels().isEmpty()) return "";
        try {
            JSONArray array = new JSONArray();
            for (Map.Entry<String, ChannelMemory> channel : stored.channels().entrySet()) {
                ChannelMemory memory = channel.getValue();
                JSONObject entry = new JSONObject();
                entry.put(KEY_ID, channel.getKey());
                if (memory.visibility() != null) entry.put(KEY_VISIBILITY, memory.visibility());
                if (memory.bilingual() != null) entry.put(KEY_BILINGUAL, memory.bilingual());
                array.put(entry);
            }
            JSONObject root = new JSONObject();
            if (stored.style() != null) root.put(KEY_STYLE, stored.style());
            root.put(KEY_CHANNELS, array);
            return root.toString();
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not encode caption channel memory", ex);
            return "";
        }
    }
}
