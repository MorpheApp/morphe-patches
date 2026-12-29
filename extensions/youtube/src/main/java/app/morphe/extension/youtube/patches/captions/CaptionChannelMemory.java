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
    /**
     * Bilingual choice made before the channel of the video was known.
     */
    @Nullable
    private static String pendingBilingualVideoId;
    private static boolean pendingBilingualChoice;

    private CaptionChannelMemory() {}

    static boolean isVisibilityMemoryEnabled() {
        return Settings.CAPTION_CHANNEL_MEMORY.get();
    }

    static boolean isBilingualMemoryEnabled() {
        return Settings.BILINGUAL_CAPTION_CHANNEL_MEMORY.get();
    }

    /**
     * @return If bilingual captions can be on for some video.
     */
    static boolean canEnableBilingual() {
        return Settings.DUAL_CAPTIONS_ENABLED.get() || isBilingualMemoryEnabled();
    }

    /**
     * Saved choices apply only to the video of the regular player while it is in front.
     */
    static boolean isBilingualEnabledForVideo(@Nullable String videoId) {
        final boolean fallback = Settings.DUAL_CAPTIONS_ENABLED.get();
        if (!isBilingualMemoryEnabled() || VideoInformation.isShortsPlayerInFront()
                || videoId == null || videoId.isEmpty()) {
            return fallback;
        }
        synchronized (CaptionChannelMemory.class) {
            if (videoId.equals(pendingBilingualVideoId)) return pendingBilingualChoice;
        }
        Boolean saved = get(Choice.BILINGUAL, regularChannelId(videoId));
        return saved != null ? saved : fallback;
    }

    /**
     * @param captionVideoId Video of the captions, or null if it is not known.
     * @return Channel of the video of the regular player.
     *         Null if it is not known yet, or if the captions belong to another video.
     */
    @Nullable
    static String regularChannelId(@Nullable String captionVideoId) {
        return channelIdForCaptions(captionVideoId, VideoInformation.getRegularPlayerVideoId(),
                VideoInformation.getRegularChannelId());
    }

    /**
     * @param loadedVideoId Empty if the player did not publish its video yet. The channel is cleared
     *                      when a video starts, so a channel that is set is already the new one.
     */
    @Nullable
    static String channelIdForCaptions(@Nullable String captionVideoId, String loadedVideoId, String channelId) {
        if (channelId.isEmpty()) return null;
        return captionVideoId == null || loadedVideoId.isEmpty() || captionVideoId.equals(loadedVideoId)
                ? channelId : null;
    }

    /**
     * Saves a change of the Bilingual captions switch. With channel memory it is saved only for the
     * channel, and the default of other channels does not change. Shorts always change the default.
     *
     * @param videoId Regular video the switch was changed for.
     */
    static synchronized void saveBilingualChoice(String videoId, boolean enabled) {
        if (!isBilingualMemoryEnabled()) {
            Settings.DUAL_CAPTIONS_ENABLED.save(enabled);
            // Turning on channel memory again must not restore choices older than this one.
            clear(Choice.BILINGUAL);
        } else if (VideoInformation.isShortsPlayerInFront() || videoId.isEmpty()) {
            Settings.DUAL_CAPTIONS_ENABLED.save(enabled);
        } else if (set(Choice.BILINGUAL, regularChannelId(videoId), enabled)) {
            pendingBilingualVideoId = null;
        } else {
            pendingBilingualVideoId = videoId;
            pendingBilingualChoice = enabled;
        }
    }

    /**
     * Saves a bilingual choice that was made before the channel of the video was known.
     */
    static synchronized void savePendingBilingualChoice() {
        if (pendingBilingualVideoId != null
                && pendingBilingualVideoId.equals(VideoInformation.getRegularPlayerVideoId())
                && set(Choice.BILINGUAL, VideoInformation.getRegularChannelId(), pendingBilingualChoice)) {
            pendingBilingualVideoId = null;
        }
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
        if (choice == Choice.BILINGUAL) {
            pendingBilingualVideoId = null;
        }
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
            JSONObject root = new JSONObject(json);
            JSONArray array = root.getJSONArray(KEY_CHANNELS);
            for (int i = 0, length = array.length(); i < length; i++) {
                JSONObject entry = array.getJSONObject(i);
                ChannelMemory memory = new ChannelMemory(
                        entry.has(KEY_VISIBILITY) ? entry.getBoolean(KEY_VISIBILITY) : null,
                        entry.has(KEY_BILINGUAL) ? entry.getBoolean(KEY_BILINGUAL) : null);
                String id = entry.getString(KEY_ID);
                if (!id.isEmpty() && !memory.isEmpty()) channels.put(id, memory);
            }
            return new Stored(root.optString(KEY_STYLE, null), capped(channels));
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not parse caption channel memory", ex);
            return new Stored(null, new LinkedHashMap<>());
        }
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
