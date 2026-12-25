/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.returnyoutubedislike.requests;

import androidx.annotation.Nullable;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * The puzzle Return YouTube Dislike sends for a registration or a vote,
 * which takes some time to solve so the API is not flooded with calls.
 */
final class RegistrationPuzzle {

    private static final int CHALLENGE_LENGTH = 16;

    private RegistrationPuzzle() {
    }

    /**
     * @param difficulty How many zero bits the hash of the solution and the challenge starts with.
     * @return The 4 bytes that solve the puzzle, or null if no solution is found.
     */
    @Nullable
    static byte[] solve(byte[] challenge, int difficulty) {
        byte[] buffer = new byte[4 + CHALLENGE_LENGTH];
        System.arraycopy(challenge, 0, buffer, 4, CHALLENGE_LENGTH);

        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-512");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex); // should never happen
        }

        final int maxCount = (int) (Math.pow(2, difficulty + 1) * 5);
        for (int i = 0; i < maxCount; i++) {
            buffer[0] = (byte) i;
            buffer[1] = (byte) (i >> 8);
            buffer[2] = (byte) (i >> 16);
            buffer[3] = (byte) (i >> 24);

            if (countLeadingZeroes(md.digest(buffer)) >= difficulty) {
                return new byte[]{buffer[0], buffer[1], buffer[2], buffer[3]};
            }
        }
        return null;
    }

    /**
     * @return Number of zero bits before the first bit that is set.
     */
    static int countLeadingZeroes(byte[] bytes) {
        int zeroes = 0;
        for (byte b : bytes) {
            final int value = b & 0xFF;
            if (value != 0) {
                return zeroes + Integer.numberOfLeadingZeros(value) - (Integer.SIZE - Byte.SIZE);
            }
            zeroes += Byte.SIZE;
        }
        return zeroes;
    }
}
