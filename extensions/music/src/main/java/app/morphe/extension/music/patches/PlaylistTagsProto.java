/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import com.google.protobuf.WireFormat;

import app.morphe.extension.music.patches.components.SongMenuFilter;
import app.morphe.extension.shared.Logger;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads playlist ids, titles and browse ids from the serialized protos of Library grid items and flyout menus.
 */
@SuppressWarnings("unused")
final class PlaylistTagsProto {

    // Fields of the Library grid item (MusicTwoRowItemRenderer).
    private static final int GRID_ITEM_TITLE = 3;
    private static final int GRID_ITEM_NAVIGATION = 5;
    private static final int GRID_ITEM_SECONDARY_NAVIGATION = 10;

    // Fields of formatted text.
    private static final int TEXT_RUNS = 1;
    private static final int TEXT_RUN_TEXT = 1;

    // Command extensions. Same numbers as AndroidAutoBrowseResponseParser.
    private static final int BROWSE_ENDPOINT = 48_687_626;
    private static final int BROWSE_ID = 2;
    private static final int WATCH_PLAYLIST_ENDPOINT = 52_666_186;
    private static final int WATCH_PLAYLIST_ID = 1;

    /**
     * Browse id of a playlist page.
     */
    private static final String PLAYLIST_BROWSE_PREFIX = "VL";
    /**
     * Radio and mix playlists, which are generated from the item and are not the item itself.
     */
    private static final String RADIO_PLAYLIST_PREFIX = "RD";
    /**
     * Album playlists. Albums are shown with their album browse id in the Library, so they can't be filtered.
     */
    private static final String ALBUM_PLAYLIST_PREFIX = "OLAK5uy";
    private static final Pattern PLAYLIST_ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{2,}");

    /**
     * Nesting limit of the generic scan, so malformed data cannot recurse deeply.
     */
    private static final int MAX_SCAN_DEPTH = 32;

    /**
     * Longest value the menu scan compares with the known playlists. Playlist ids are about 34 characters.
     */
    private static final int MAX_ID_LENGTH = 64;

    record GridItem(String playlistId, String title) {
    }

    private PlaylistTagsProto() {
    }

    /**
     * @return The playlist of a Library grid item, or null if the item is not a playlist,
     *         such as an artist or a podcast.
     */
    @Nullable
    static GridItem readGridItem(byte[] item) {
        String playlistId = null;
        String title = "";
        try {
            ProtoMessage message = new ProtoMessage(item);
            for (int field : new int[]{GRID_ITEM_NAVIGATION, GRID_ITEM_SECONDARY_NAVIGATION}) {
                playlistId = playlistIdFromBrowseId(
                        message.messagePath(field, BROWSE_ENDPOINT).stringField(BROWSE_ID));
                if (playlistId != null) break;
            }

            StringBuilder text = new StringBuilder();
            for (ProtoMessage run : message.messageField(GRID_ITEM_TITLE).repeatedMessageField(TEXT_RUNS)) {
                text.append(run.stringField(TEXT_RUN_TEXT));
            }
            title = text.toString();
        } catch (IllegalArgumentException ex) {
            // Items that are not a grid item, such as elements. The whole item is scanned instead.
            Logger.printDebug(() -> "Could not read the grid item fields: " + ex.getMessage());
        }

        if (playlistId == null) {
            ScanResult scan = new ScanResult();
            scan(item, 0, item.length, 0, scan);
            playlistId = scan.firstBrowsePlaylistId;
        }

        return playlistId == null ? null : new GridItem(playlistId, title);
    }

    /**
     * @return The first browse id of a Library item, or null if the item has none.
     */
    @Nullable
    static String readGridItemBrowseId(byte[] item) {
        try {
            ProtoMessage message = new ProtoMessage(item);
            for (int field : new int[]{GRID_ITEM_NAVIGATION, GRID_ITEM_SECONDARY_NAVIGATION}) {
                String browseId = message.messagePath(field, BROWSE_ENDPOINT).stringField(BROWSE_ID);
                if (!browseId.isEmpty()) return browseId;
            }
        } catch (IllegalArgumentException ex) {
            // Items that are not a grid item, such as elements. The whole item is scanned instead.
            Logger.printDebug(() -> "Could not read the grid item browse id: " + ex.getMessage());
        }

        ScanResult scan = new ScanResult();
        scan(item, 0, item.length, 0, scan);
        return scan.firstBrowseId;
    }

    /**
     * @param knownPlaylistIds Playlists seen in the Library. The menu of an empty playlist has no
     *                         action to play or open it, but it keeps the id in other actions.
     * @return The playlist a flyout menu belongs to, or null if the menu is not for a playlist.
     */
    @Nullable
    static String findMenuPlaylistId(byte[] menu, Set<String> knownPlaylistIds) {
        // Song menus of a playlist page name the playlist in their commands.
        if (SongMenuFilter.findLikeButtonVideoId(menu) != null) return null;
        ScanResult scan = new ScanResult();
        scan(menu, 0, menu.length, 0, scan);

        String best = null;
        int bestScore = 0;
        for (Map.Entry<String, Integer> entry : scan.scores.entrySet()) {
            if (entry.getValue() > bestScore) {
                best = entry.getKey();
                bestScore = entry.getValue();
            }
        }
        if (best != null) return best;

        for (String text : scan.texts) {
            if (knownPlaylistIds.contains(text)) return text;
            String id = playlistIdFromBrowseId(text);
            if (id != null && knownPlaylistIds.contains(id)) return id;
        }
        return null;
    }

    /**
     * A track of a playlist.
     *
     * @param occurrence Set video ID of the track in the playlist, or empty if unknown.
     */
    record Entry(String playlist, String occurrence, String video) {
        /**
         * @return If both are the same track, where an unknown occurrence matches any.
         */
        boolean sameTrack(Entry other) {
            return playlist.equals(other.playlist) && video.equals(other.video)
                    && (occurrence.isEmpty() || other.occurrence.isEmpty() || occurrence.equals(other.occurrence));
        }
    }

    /**
     * Most tracks a menu can name: the play and remove commands of the track and of its replacement.
     */
    private static final int MAX_MENU_ENTRIES = 4;
    private static final int MAX_ENTRY_SCAN_BYTES = 512 * 1024;

    private static final int[] MENU_ITEM_RENDERERS = {66_441_108, 66_441_155, 77_258_115, 77_262_503};
    private static final int MENU_ITEM_COMMAND = 3;
    private static final int MENU_RENDERER = 66_439_850;
    private static final int MENU_ENDPOINT = 98_150_882;
    private static final int QUEUE_ADD_ENDPOINT = 163_162_354;
    private static final int PLAYLIST_EDIT_ENDPOINT = 60_666_189;
    private static final int PLAYLIST_EDIT_ID = 1;
    private static final int PLAYLIST_EDIT_ACTIONS = 2;
    private static final int EDIT_ACTION_SET_VIDEO_ID = 3;
    private static final int EDIT_ACTION_TYPE = 6;
    private static final int EDIT_ACTION_VIDEO_ID = 17;
    private static final int EDIT_ACTION_REMOVE_VIDEO = 2;
    private static final int WATCH_ENDPOINT = 48_687_757;
    private static final int WATCH_VIDEO_ID = 1;
    private static final int WATCH_PLAYLIST = 2;
    private static final int WATCH_SET_VIDEO_ID = 13;

    /**
     * @return The exact track a queue item plays, or null if it is not one playlist track.
     */
    @Nullable
    static Entry entry(@Nullable byte[] navigation) {
        Set<Entry> entries = entries(navigation, false, "", false);
        return entries.size() == 1 ? entries.iterator().next() : null;
    }

    /**
     * @return The track a row of a playlist page plays, or null if it plays no single track of the playlist.
     */
    @Nullable
    static Entry rowEntry(@Nullable byte[] row, @Nullable String playlist) {
        if (playlist == null || !isPlaylistId(playlist)) return null;
        Set<Entry> candidates = entries(row, true, playlist, true);
        if (candidates.size() > MAX_MENU_ENTRIES) return null;

        Entry entry = null;
        boolean distinctOccurrences = false;
        for (Entry candidate : candidates) {
            if (!playlist.equals(candidate.playlist())
                    || entry != null && !entry.video().equals(candidate.video())) return null;
            if (entry == null) entry = candidate;
            else if (!entry.occurrence().equals(candidate.occurrence())) distinctOccurrences = true;
        }
        return entry != null && distinctOccurrences ? new Entry(playlist, "", entry.video()) : entry;
    }

    /**
     * @return The track of a row of a playlist page, where the page has the browse ID VL + playlist ID.
     */
    @Nullable
    static Entry pageRowEntry(@Nullable byte[] row, @Nullable String browseId) {
        if (browseId == null || !browseId.startsWith(PLAYLIST_BROWSE_PREFIX)) return null;
        return rowEntry(row, browseId.substring(PLAYLIST_BROWSE_PREFIX.length()));
    }

    /**
     * @return The track a menu belongs to, or null if the menu names no single track.
     */
    @Nullable
    static Entry menuEntry(@Nullable byte[] menu) {
        return singleTrack(entries(menu, true, "", false));
    }

    /**
     * @return The track of a row tap, with the occurrence its menu adds, or null if the menu is of another track.
     */
    @Nullable
    static Entry menuEntry(byte[] tap, byte[] menu) {
        Entry row = menuEntry(tap);
        if (row == null || !menuAgreesWith(menu, row, row.video())) return null;
        Entry action = singleTrack(entries(menu, true, row.playlist(), false));
        return row.occurrence().isEmpty() && action != null ? action : row;
    }

    @Nullable
    private static Entry singleTrack(Set<Entry> entries) {
        Entry selected = null;
        for (Entry candidate : entries) {
            if (selected != null && !selected.sameTrack(candidate)) return null;
            if (selected == null || selected.occurrence().isEmpty()) selected = candidate;
        }
        return selected;
    }

    /**
     * @return The track with the occurrence of the remove command of its menu, if the track has none yet.
     */
    static Entry withMenuOccurrence(Entry row, byte[] menu) {
        if (!row.occurrence().isEmpty()) return row;
        String occurrence = "";
        for (var item : new ProtoMessage(menu).repeatedMessageField(1)) {
            var action = removeAction(item, row.playlist());
            if (action == null) continue;
            String video = action.stringField(EDIT_ACTION_VIDEO_ID);
            String candidate = action.stringField(EDIT_ACTION_SET_VIDEO_ID);
            if (!video.isEmpty() && !row.video().equals(video) || candidate.isEmpty()) continue;
            if (!occurrence.isEmpty() && !occurrence.equals(candidate)) return row;
            occurrence = candidate;
        }
        return occurrence.isEmpty() ? row : new Entry(row.playlist(), occurrence, row.video());
    }

    /**
     * @param displayed Video the menu shows, which is the replacement of a replaced track.
     * @return If every track the menu names is the source or the displayed track.
     */
    static boolean menuAgreesWith(byte[] menu, Entry source, String displayed) {
        Set<Entry> entries = entries(menu, true, source.playlist(), false);
        Entry seenSource = source;
        Entry seenDisplayed = new Entry(source.playlist(), source.occurrence(), displayed);
        for (Entry candidate : entries) {
            if (candidate.video().equals(source.video())) {
                if (!seenSource.sameTrack(candidate)) return false;
                if (seenSource.occurrence().isEmpty()) seenSource = candidate;
            } else {
                if (!seenDisplayed.sameTrack(candidate)) return false;
                if (seenDisplayed.occurrence().isEmpty()) seenDisplayed = candidate;
            }
        }
        return entries.size() <= MAX_MENU_ENTRIES;
    }

    /**
     * @return If a menu item removes exactly this track from its playlist.
     */
    static boolean isRemoveAction(ProtoMessage item, Entry source) {
        var action = removeAction(item, source.playlist());
        if (action == null || !source.occurrence().equals(action.stringField(EDIT_ACTION_SET_VIDEO_ID))) return false;
        String video = action.stringField(EDIT_ACTION_VIDEO_ID);
        return source.video().equals(video) || !source.occurrence().isEmpty() && video.isEmpty();
    }

    /**
     * @return If a menu item removes a track from any playlist.
     */
    static boolean isRemoveAction(ProtoMessage item) {
        for (int renderer : MENU_ITEM_RENDERERS) {
            for (var action : item.messagePath(renderer, MENU_ITEM_COMMAND, PLAYLIST_EDIT_ENDPOINT)
                    .repeatedMessageField(PLAYLIST_EDIT_ACTIONS)) {
                if (action.varintField(EDIT_ACTION_TYPE) == EDIT_ACTION_REMOVE_VIDEO) return true;
            }
        }
        return false;
    }

    /**
     * @return The single remove action of a menu item for a playlist, or null if it has none.
     */
    @Nullable
    private static ProtoMessage removeAction(ProtoMessage item, String playlist) {
        for (int renderer : MENU_ITEM_RENDERERS) {
            var edit = item.messagePath(renderer, MENU_ITEM_COMMAND, PLAYLIST_EDIT_ENDPOINT);
            if (!playlist.equals(edit.stringField(PLAYLIST_EDIT_ID))) continue;
            var actions = edit.repeatedMessageField(PLAYLIST_EDIT_ACTIONS);
            if (actions.size() == 1 && actions.get(0).varintField(EDIT_ACTION_TYPE) == EDIT_ACTION_REMOVE_VIDEO) {
                return actions.get(0);
            }
        }
        return null;
    }

    /**
     * @param menu            If the data is a menu or a row, which can name tracks without an occurrence.
     * @param playlistContext Playlist of tracks that name none, or empty.
     * @param rowOnly         Skips the menu and queue commands of a row.
     */
    private static Set<Entry> entries(@Nullable byte[] data, boolean menu, String playlistContext, boolean rowOnly) {
        Set<Entry> entries = new LinkedHashSet<>();
        if (data != null && data.length <= MAX_ENTRY_SCAN_BYTES) {
            scanEntries(data, 0, data.length, 0, entries, menu, playlistContext, rowOnly);
        }
        return entries;
    }

    private static void scanEntries(byte[] data, int start, int end, int depth, Set<Entry> entries,
                                    boolean menu, String playlistContext, boolean rowOnly) {
        final int limit = menu ? MAX_MENU_ENTRIES : 1;
        if (depth > MAX_SCAN_DEPTH) return;
        WireReader reader = new WireReader(data, start, end);
        while (reader.position < end && entries.size() <= limit) {
            long tag = reader.readTag();
            if (tag < 0) return;
            int wireType = WireFormat.getTagWireType((int) tag);
            if (wireType != WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                if (!reader.skipValue(wireType)) return;
                continue;
            }
            int valueStart = reader.readLengthDelimited();
            if (valueStart < 0) return;
            int field = WireFormat.getTagFieldNumber((int) tag);
            if (rowOnly && (field == MENU_RENDERER || field == MENU_ENDPOINT || field == QUEUE_ADD_ENDPOINT)) {
                continue;
            }

            try {
                if (field == WATCH_ENDPOINT) {
                    var watch = new ProtoMessage(Arrays.copyOfRange(data, valueStart, reader.position));
                    String occurrence = watch.stringField(WATCH_SET_VIDEO_ID);
                    if (menu || !occurrence.isEmpty()) {
                        addEntry(entries, watch.stringField(WATCH_PLAYLIST), occurrence,
                                watch.stringField(WATCH_VIDEO_ID), menu ? playlistContext : "");
                    }
                    continue;
                }
                if (menu && !rowOnly && field == PLAYLIST_EDIT_ENDPOINT) {
                    var edit = new ProtoMessage(Arrays.copyOfRange(data, valueStart, reader.position));
                    var actions = edit.repeatedMessageField(PLAYLIST_EDIT_ACTIONS);
                    if (actions.size() == 1 && actions.get(0).varintField(EDIT_ACTION_TYPE) == EDIT_ACTION_REMOVE_VIDEO) {
                        addEntry(entries, edit.stringField(PLAYLIST_EDIT_ID),
                                actions.get(0).stringField(EDIT_ACTION_SET_VIDEO_ID),
                                actions.get(0).stringField(EDIT_ACTION_VIDEO_ID), "");
                    }
                    continue;
                }
                if (menu && field == QUEUE_ADD_ENDPOINT) {
                    var target = new ProtoMessage(Arrays.copyOfRange(data, valueStart, reader.position)).messageField(1);
                    addEntry(entries, target.stringField(WATCH_PLAYLIST), "",
                            target.stringField(WATCH_VIDEO_ID), playlistContext);
                }
            } catch (IllegalArgumentException ex) {
                Logger.printDebug(() -> "Could not read playlist track command", ex);
                continue;
            }
            scanEntries(data, valueStart, reader.position, depth + 1, entries, menu, playlistContext, rowOnly);
        }
    }

    private static void addEntry(Set<Entry> entries, String playlist, String occurrence, String video,
                                 String playlistContext) {
        if (playlist.isEmpty()) playlist = playlistContext;
        if (ReplacementMappings.isVideoId(video) && isPlaylistId(playlist)) {
            entries.add(new Entry(playlist, occurrence, video));
        }
    }

    private static String playlistIdFromBrowseId(@Nullable String browseId) {
        if (browseId == null || !browseId.startsWith(PLAYLIST_BROWSE_PREFIX)) return null;
        String id = browseId.substring(PLAYLIST_BROWSE_PREFIX.length());
        return isPlaylistId(id) ? id : null;
    }

    static boolean isPlaylistId(String id) {
        return !id.startsWith(RADIO_PLAYLIST_PREFIX)
                && !id.startsWith(ALBUM_PLAYLIST_PREFIX)
                && PLAYLIST_ID_PATTERN.matcher(id).matches();
    }

    private static final class ScanResult {
        @Nullable
        String firstBrowsePlaylistId;
        @Nullable
        String firstBrowseId;
        /**
         * Playlist id to score. A browse endpoint to the playlist page counts more than a play action.
         */
        final Map<String, Integer> scores = new HashMap<>();
        /**
         * Short values that look like ids, in the order they appear.
         */
        final Set<String> texts = new LinkedHashSet<>();

        void add(String playlistId, int score) {
            scores.merge(playlistId, score, Integer::sum);
        }
    }

    /**
     * Walks every nested message and collects playlist browse endpoints and watch playlist endpoints.
     * Scanning a length delimited field stops where it does not parse as a message, such as a string.
     */
    private static void scan(byte[] data, int start, int end, int depth, ScanResult result) {
        if (depth > MAX_SCAN_DEPTH) return;

        WireReader reader = new WireReader(data, start, end);
        while (reader.position < end) {
            long readTag = reader.readTag();
            if (readTag < 0) return;
            int tag = (int) readTag;

            int wireType = WireFormat.getTagWireType(tag);
            if (wireType != WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                if (!reader.skipValue(wireType)) return;
                continue;
            }

            int valueStart = reader.readLengthDelimited();
            if (valueStart < 0) return;
            int valueEnd = reader.position;
            int length = valueEnd - valueStart;

            int fieldNumber = WireFormat.getTagFieldNumber(tag);
            if (fieldNumber == BROWSE_ENDPOINT) {
                String browseId = readStringField(data, valueStart, valueEnd, BROWSE_ID);
                if (result.firstBrowseId == null) result.firstBrowseId = browseId;
                String id = playlistIdFromBrowseId(browseId);
                if (id != null) {
                    if (result.firstBrowsePlaylistId == null) result.firstBrowsePlaylistId = id;
                    result.add(id, 2);
                }
            } else if (fieldNumber == WATCH_PLAYLIST_ENDPOINT) {
                String id = readStringField(data, valueStart, valueEnd, WATCH_PLAYLIST_ID);
                if (id != null && isPlaylistId(id)) result.add(id, 1);
            } else if (length >= 2 && length <= MAX_ID_LENGTH) {
                String text = new String(data, valueStart, length, StandardCharsets.UTF_8);
                if (PLAYLIST_ID_PATTERN.matcher(text).matches()) result.texts.add(text);
            }

            scan(data, valueStart, valueEnd, depth + 1, result);
        }
    }

    /**
     * @return The first string of a field in a message, or null if the message has none or does not parse.
     */
    @Nullable
    private static String readStringField(byte[] data, int start, int end, int fieldNumber) {
        WireReader reader = new WireReader(data, start, end);
        while (reader.position < end) {
            long readTag = reader.readTag();
            if (readTag < 0) return null;
            int tag = (int) readTag;

            int wireType = WireFormat.getTagWireType(tag);
            if (wireType != WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                if (!reader.skipValue(wireType)) return null;
                continue;
            }

            int valueStart = reader.readLengthDelimited();
            if (valueStart < 0) return null;
            if (WireFormat.getTagFieldNumber(tag) == fieldNumber) {
                return new String(data, valueStart, reader.position - valueStart, StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    /**
     * Reads protobuf wire data that may not be a message, such as a string or packed values,
     * the same way as CodedInputStream. Instead of throwing, a read returns -1 or false if the data
     * does not parse. Groups are not read, because the protos of the app do not use them.
     */
    private static final class WireReader {
        /**
         * Longest varint. A longer one is malformed.
         */
        private static final int MAX_VARINT_BYTES = 10;

        private final byte[] data;
        private final int end;
        int position;

        WireReader(byte[] data, int start, int end) {
            this.data = data;
            this.position = start;
            this.end = end;
        }

        /**
         * @return The lower 32 bits of the varint as an unsigned value, or -1 if the varint is malformed.
         */
        private long readVarint32() {
            long result = 0;
            for (int i = 0; i < MAX_VARINT_BYTES && position < end; i++) {
                byte b = data[position++];
                result |= (long) (b & 0x7F) << (7 * i);
                if (b >= 0) return result & 0xFFFFFFFFL;
            }
            return -1;
        }

        /**
         * @return The tag as an unsigned value, or -1 if it is malformed.
         */
        long readTag() {
            long tag = readVarint32();
            return tag < 0 || WireFormat.getTagFieldNumber((int) tag) == 0 ? -1 : tag;
        }

        /**
         * Skips a length delimited value.
         *
         * @return The start of the value, or -1 if it is malformed.
         */
        int readLengthDelimited() {
            long length = readVarint32();
            if (length < 0 || length > end - position) return -1;
            int valueStart = position;
            position += (int) length;
            return valueStart;
        }

        /**
         * Skips a value that is not length delimited.
         *
         * @return False if the value is malformed or is a group.
         */
        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean skipValue(int wireType) {
            return switch (wireType) {
                case WireFormat.WIRETYPE_VARINT -> readVarint32() >= 0;
                case WireFormat.WIRETYPE_FIXED64 -> skipBytes(8);
                case WireFormat.WIRETYPE_FIXED32 -> skipBytes(4);
                default -> false;
            };
        }

        private boolean skipBytes(int count) {
            if (count > end - position) return false;
            position += count;
            return true;
        }
    }
}
