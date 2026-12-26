/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6159
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import androidx.annotation.Nullable;

/**
 * A device on the Wi-Fi network that plays the audio stream of the phone.
 */
interface Speaker {

    /**
     * What the speaker plays.
     */
    enum Source {
        /**
         * The stream of the phone.
         */
        STREAM,
        /**
         * Something else, such as music of another app.
         */
        OTHER,
        /**
         * Nothing, or unknown.
         */
        NONE
    }

    /**
     * @return An id that stays the same for the device.
     */
    String id();

    String name();

    String ip();

    /**
     * @return The second line of the device in the speaker sheet.
     */
    String description();

    /**
     * @return If the stream is loaded again for each track, so the speaker shows the track. This cuts
     *         the audio the speaker still buffered, so the next track waits for the speaker to play it.
     *         Otherwise, the stream plays on through track changes, and the track shown is the one
     *         playing when the stream was last loaded. Only for {@link TrackChange#CONTINUOUS}.
     */
    boolean loadsEachTrack();

    /**
     * @return How the user wants this kind of speaker to change tracks.
     */
    TrackChange trackChange();

    /**
     * Makes the speaker play the stream after the one it plays now, which ends where this one begins.
     * Blocks until the speaker answers, if it answers.
     *
     * @return If the speaker took the stream. Otherwise, it must be loaded with {@link #playStream}.
     */
    boolean playNextStream(String streamUrl, @Nullable TrackInfo track);

    /**
     * Makes the speaker play the stream, with the track shown on the speaker. Does not block.
     */
    void playStream(String streamUrl, @Nullable TrackInfo track);

    /**
     * Stops the playback. Does not block.
     */
    void stop();

    /**
     * Sets the volume in percent. Does not block.
     */
    void setVolume(int volume);

    /**
     * Blocks until the speaker answers.
     *
     * @return The volume in percent, or null if unknown.
     */
    @Nullable
    Integer getVolume();

    /**
     * Blocks until the speaker answers.
     */
    Source getSource();

    /**
     * Blocks until the speaker answers.
     *
     * @return If the speaker stopped playing, such as after the connection dropped.
     */
    boolean isStopped();

    /**
     * Can block until the speaker answers.
     *
     * @return Seconds of the stream the speaker played since it loaded it, or null if unknown.
     */
    @Nullable
    Double getPlayedSeconds();
}
