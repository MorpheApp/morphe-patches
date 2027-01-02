/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;

/**
 * A Sonos speaker or other UPnP media renderer.
 *
 * @param udn Unique device name from the device description.
 */
record SonosDevice(String ip, String name, String udn, String modelName,
                   String avTransportControlUrl, String renderingControlUrl) implements Speaker {

    @Override
    public String id() {
        return udn;
    }

    @Override
    public String description() {
        return modelName.isEmpty() ? ip : modelName + " · " + ip;
    }

    /**
     * The speaker apps show the track.
     */
    @Override
    public boolean loadsEachTrack() {
        return true;
    }

    @Override
    public TrackChange trackChange() {
        return Settings.CASTING_UPNP_TRACK_CHANGE.get();
    }

    @Override
    public boolean playNextStream(String streamUrl, @Nullable TrackInfo track) {
        return SonosSoapClient.setNextStream(this, streamUrl, track);
    }

    @Override
    public void playStream(String streamUrl, @Nullable TrackInfo track) {
        SonosSoapClient.playStream(this, streamUrl, track);
    }

    @Override
    public void stop() {
        SonosSoapClient.stop(this);
    }

    @Override
    public void setVolume(int volume) {
        SonosSoapClient.setVolume(this, volume);
    }

    @Nullable
    @Override
    public Integer getVolume() {
        return SonosSoapClient.getVolume(this);
    }

    @Override
    public Source getSource() {
        String sourceUri = SonosSoapClient.getSourceUri(this);
        if (sourceUri == null || sourceUri.isEmpty()) {
            return Source.NONE;
        }
        return LocalStreamServer.isStreamUrl(sourceUri) ? Source.STREAM : Source.OTHER;
    }

    @Override
    public boolean isStopped() {
        String state = SonosSoapClient.getTransportState(this);
        return "STOPPED".equals(state) || "NO_MEDIA_PRESENT".equals(state);
    }

    @Nullable
    @Override
    public Double getPlayedSeconds() {
        return SonosSoapClient.getPlayedSeconds(this);
    }

    @NonNull
    @Override
    public String toString() {
        return name + " (" + ip + ")";
    }
}
