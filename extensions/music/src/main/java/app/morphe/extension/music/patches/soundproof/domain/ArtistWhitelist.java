/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5886
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.soundproof.domain;

import java.util.HashSet;
import java.util.Set;

/**
 * Artists whose tracks are never skipped, whatever their votes say.
 * <p>
 * It is the text of a setting with one artist name per line, so it can also be edited by hand.
 * A line names an artist when both give the same SoundProof id, so case, extra spaces and the
 * topic channel suffix do not matter.
 */
public final class ArtistWhitelist {

    private static final String LINE_SEPARATOR = "\n";

    private final Set<String> artistIds;

    private ArtistWhitelist(Set<String> artistIds) {
        this.artistIds = artistIds;
    }

    /**
     * @param lines One artist name per line. Blank lines are ignored.
     */
    public static ArtistWhitelist parse(String lines) {
        Set<String> artistIds = new HashSet<>();
        for (String line : lines.split(LINE_SEPARATOR)) {
            String artistId = ArtistNameNormalizer.toArtistId(line);
            if (!artistId.isEmpty()) {
                artistIds.add(artistId);
            }
        }
        return new ArtistWhitelist(artistIds);
    }

    public boolean contains(ArtistRecord artist) {
        return contains(artist.id(), artist.name());
    }

    public boolean contains(VoteTarget target) {
        return contains(target.id(), target.name());
    }

    /**
     * The database id is checked as well as the name, as a few ids are not exactly the
     * normalized name.
     */
    private boolean contains(String artistId, String artistName) {
        return artistIds.contains(artistId)
                || artistIds.contains(ArtistNameNormalizer.toArtistId(artistName));
    }

    /**
     * @return The lines of {@link #remove(String, VoteTarget)}, followed by the name of the artist.
     */
    public static String add(String lines, VoteTarget target) {
        String otherLines = remove(lines, target);
        if (otherLines.isEmpty()) {
            return target.name();
        } else {
            return otherLines + LINE_SEPARATOR + target.name();
        }
    }

    /**
     * @return The lines without the ones naming the artist and without blank lines.
     *         The other lines are kept as written.
     */
    public static String remove(String lines, VoteTarget target) {
        String targetNameId = ArtistNameNormalizer.toArtistId(target.name());
        StringBuilder otherLines = new StringBuilder();
        for (String line : lines.split(LINE_SEPARATOR)) {
            String artistId = ArtistNameNormalizer.toArtistId(line);
            if (artistId.isEmpty() || artistId.equals(target.id()) || artistId.equals(targetNameId)) {
                continue;
            }
            if (otherLines.length() > 0) {
                otherLines.append(LINE_SEPARATOR);
            }
            otherLines.append(line);
        }
        return otherLines.toString();
    }
}
