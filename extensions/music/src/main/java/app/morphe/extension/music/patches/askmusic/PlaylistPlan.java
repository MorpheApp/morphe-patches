package app.morphe.extension.music.patches.askmusic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class PlaylistPlan {
    private final String title;
    private final String description;
    private final String accentColorHex;
    private final List<TrackSuggestion> tracks;

    public PlaylistPlan(String title, String description, String accentColorHex, List<TrackSuggestion> tracks) {
        this.title = title;
        this.description = description;
        this.accentColorHex = (accentColorHex != null && accentColorHex.matches("^#[0-9A-Fa-f]{6}$"))
                ? accentColorHex : "#6D28D9";
        this.tracks = new ArrayList<>(tracks);
    }

    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public String getAccentColorHex() { return accentColorHex; }
    public List<TrackSuggestion> getTracks() { return Collections.unmodifiableList(tracks); }

    public PlaylistPlan withReplacedTrack(int index, TrackSuggestion newTrack) {
        List<TrackSuggestion> updated = new ArrayList<>(this.tracks);
        updated.set(index, newTrack);
        return new PlaylistPlan(title, description, accentColorHex, updated);
    }

    public static final class TrackSuggestion {
        private final String title;
        private final String artist;
        private final String searchQuery;
        private final String reason;
        private boolean locked;
        private String resolvedVideoId;

        public TrackSuggestion(String title, String artist, String searchQuery, String reason) {
            this.title = title;
            this.artist = artist;
            this.searchQuery = searchQuery;
            this.reason = reason;
        }

        public String getTitle() { return title; }
        public String getArtist() { return artist; }
        public String getSearchQuery() { return searchQuery; }
        public String getReason() { return reason; }

        public boolean isLocked() { return locked; }
        public void setLocked(boolean locked) { this.locked = locked; }

        public String getResolvedVideoId() { return resolvedVideoId; }
        public void setResolvedVideoId(String resolvedVideoId) { this.resolvedVideoId = resolvedVideoId; }
    }
}
