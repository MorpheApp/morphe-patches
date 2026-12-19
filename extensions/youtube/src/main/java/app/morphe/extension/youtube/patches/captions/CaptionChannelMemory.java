/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import org.json.JSONArray;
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
    private static final int MAX_CHANNEL_ID_LENGTH = 128;

    record ChannelMemory(@Nullable Boolean visibility, @Nullable Boolean bilingual, String name) {}

    private static String cachedJson;
    private static Map<String, ChannelMemory> cached = Collections.emptyMap();

    private CaptionChannelMemory() {}

    static boolean isVisibilityMemoryEnabled() {
        return Settings.CAPTION_CHANNEL_MEMORY.get();
    }

    static boolean isBilingualMemoryEnabled() {
        return Settings.BILINGUAL_CAPTION_CHANNEL_MEMORY.get();
    }

    /**
     * Uses the saved choice only for the current video, because the channel ID belongs
     * to the foreground player.
     */
    static boolean isBilingualEnabledForVideo(@Nullable String videoId) {
        boolean fallback = Settings.DUAL_CAPTIONS_ENABLED.get();
        if (!isBilingualMemoryEnabled()) return fallback;
        if (videoId == null || !videoId.equals(VideoInformation.getVideoId())) return fallback;
        return chooseBilingual(true, getBilingual(VideoInformation.getChannelId()), fallback);
    }

    static boolean chooseBilingual(boolean memoryEnabled, @Nullable Boolean saved, boolean fallback) {
        return memoryEnabled && saved != null ? saved : fallback;
    }

    @Nullable
    static synchronized Boolean getVisibility(@Nullable String channelId) {
        ChannelMemory memory = getMemory(channelId);
        return memory == null ? null : memory.visibility();
    }

    @Nullable
    static synchronized Boolean getBilingual(@Nullable String channelId) {
        ChannelMemory memory = getMemory(channelId);
        return memory == null ? null : memory.bilingual();
    }

    /**
     * @return If the choice can be saved for the channel.
     */
    static synchronized boolean setVisibility(@Nullable String channelId, @Nullable String channelName,
                                              boolean enabled) {
        if (!isValidChannelId(channelId)) return false;
        Map<String, ChannelMemory> current = channels();
        Map<String, ChannelMemory> updated = withVisibility(current, channelId, channelName, enabled);
        if (updated != current) save(updated);
        return true;
    }

    /**
     * @return If the choice can be saved for the channel.
     */
    public static synchronized boolean setBilingual(@Nullable String channelId, @Nullable String channelName,
                                                    boolean enabled) {
        if (!isValidChannelId(channelId)) return false;
        Map<String, ChannelMemory> current = channels();
        Map<String, ChannelMemory> updated = withBilingual(current, channelId, channelName, enabled);
        if (updated != current) save(updated);
        return true;
    }

    static Map<String, ChannelMemory> withVisibility(Map<String, ChannelMemory> current, String channelId,
                                                      @Nullable String channelName, boolean enabled) {
        ChannelMemory previous = current.get(channelId);
        String name = sanitizeName(channelName);
        if (name.isEmpty() && previous != null) name = previous.name();
        ChannelMemory next = new ChannelMemory(enabled, previous == null ? null : previous.bilingual(), name);
        if (next.equals(previous)) return current;
        Map<String, ChannelMemory> updated = new LinkedHashMap<>(current);
        updated.put(channelId, next);
        return updated;
    }

    static Map<String, ChannelMemory> withBilingual(Map<String, ChannelMemory> current, String channelId,
                                                    @Nullable String channelName, boolean enabled) {
        ChannelMemory previous = current.get(channelId);
        String name = sanitizeName(channelName);
        if (name.isEmpty() && previous != null) name = previous.name();
        ChannelMemory next = new ChannelMemory(previous == null ? null : previous.visibility(), enabled, name);
        if (next.equals(previous)) return current;
        Map<String, ChannelMemory> updated = new LinkedHashMap<>(current);
        updated.put(channelId, next);
        return updated;
    }

    public static synchronized boolean hasVisibilityChoices() {
        for (ChannelMemory memory : channels().values()) {
            if (memory.visibility() != null) return true;
        }
        return false;
    }

    public static synchronized boolean hasBilingualChoices() {
        for (ChannelMemory memory : channels().values()) {
            if (memory.bilingual() != null) return true;
        }
        return false;
    }

    public static synchronized void clearVisibility() {
        Map<String, ChannelMemory> current = channels();
        Map<String, ChannelMemory> updated = withoutVisibility(current);
        if (updated != current) save(updated);
    }

    public static synchronized void clearBilingual() {
        Map<String, ChannelMemory> current = channels();
        Map<String, ChannelMemory> updated = withoutBilingual(current);
        if (updated != current) save(updated);
    }

    static Map<String, ChannelMemory> withoutVisibility(Map<String, ChannelMemory> current) {
        Map<String, ChannelMemory> updated = new LinkedHashMap<>();
        for (Map.Entry<String, ChannelMemory> entry : current.entrySet()) {
            ChannelMemory memory = entry.getValue();
            if (memory.bilingual() != null) {
                updated.put(entry.getKey(), new ChannelMemory(null, memory.bilingual(), memory.name()));
            }
        }
        return updated.equals(current) ? current : updated;
    }

    static Map<String, ChannelMemory> withoutBilingual(Map<String, ChannelMemory> current) {
        Map<String, ChannelMemory> updated = new LinkedHashMap<>();
        for (Map.Entry<String, ChannelMemory> entry : current.entrySet()) {
            ChannelMemory memory = entry.getValue();
            if (memory.visibility() != null) {
                updated.put(entry.getKey(), new ChannelMemory(memory.visibility(), null, memory.name()));
            }
        }
        return updated.equals(current) ? current : updated;
    }

    @Nullable
    private static ChannelMemory getMemory(@Nullable String channelId) {
        if (channelId == null || channelId.isEmpty()) return null;
        return channels().get(channelId);
    }

    private static boolean isValidChannelId(@Nullable String channelId) {
        return channelId != null && !channelId.isEmpty() && channelId.length() <= MAX_CHANNEL_ID_LENGTH;
    }

    private static String sanitizeName(@Nullable String channelName) {
        return channelName == null ? "" : channelName;
    }

    private static Map<String, ChannelMemory> channels() {
        String json = Settings.CAPTION_CHANNEL_MEMORY_DATA.get();
        if (json == null) json = "";
        if (!json.equals(cachedJson)) {
            cachedJson = json;
            cached = Collections.unmodifiableMap(parse(json));
        }
        return cached;
    }

    private static void save(Map<String, ChannelMemory> memory) {
        String json = encode(memory);
        cachedJson = json;
        cached = Collections.unmodifiableMap(new LinkedHashMap<>(memory));
        Settings.CAPTION_CHANNEL_MEMORY_DATA.save(json);
    }

    static Map<String, ChannelMemory> parse(String json) {
        Map<String, ChannelMemory> result = new LinkedHashMap<>();
        if (json == null || json.isEmpty()) return result;
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject entry = array.optJSONObject(i);
                if (entry == null) continue;
                String id = entry.optString("id");
                if (!isValidChannelId(id)) continue;
                Boolean visibility = entry.isNull("visibility")
                        ? null : Boolean.valueOf(entry.optBoolean("visibility"));
                Boolean bilingual = entry.isNull("bilingual")
                        ? null : Boolean.valueOf(entry.optBoolean("bilingual"));
                if (visibility == null && bilingual == null) continue;
                String name = entry.isNull("name") ? "" : entry.optString("name");
                result.put(id, new ChannelMemory(visibility, bilingual, name));
            }
        } catch (Exception ex) {
            // A malformed stored value cannot address a channel, so ignore it until the next save.
            Logger.printInfo(() -> "Caption channel memory parse error", ex);
        }
        return result;
    }

    static String encode(Map<String, ChannelMemory> memory) {
        if (memory.isEmpty()) return "";
        try {
            JSONArray array = new JSONArray();
            for (Map.Entry<String, ChannelMemory> channel : memory.entrySet()) {
                ChannelMemory value = channel.getValue();
                if (value.visibility() == null && value.bilingual() == null) continue;
                JSONObject entry = new JSONObject();
                entry.put("id", channel.getKey());
                if (!value.name().isEmpty()) entry.put("name", value.name());
                if (value.visibility() != null) entry.put("visibility", value.visibility());
                if (value.bilingual() != null) entry.put("bilingual", value.bilingual());
                array.put(entry);
            }
            return array.length() == 0 ? "" : array.toString();
        } catch (Exception ex) {
            Logger.printException(() -> "Caption channel memory encode failure", ex);
            return "";
        }
    }
}
