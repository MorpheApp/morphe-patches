package app.morphe.extension.music.patches.askmusic;

public interface MusicBackendAdapter {
    String resolveTrackId(PlaylistPlan.TrackSuggestion track) throws Exception;
    String savePlaylist(PlaylistPlan plan) throws Exception;
}
