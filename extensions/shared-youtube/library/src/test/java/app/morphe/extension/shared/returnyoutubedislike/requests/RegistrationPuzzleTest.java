/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.returnyoutubedislike.requests;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.Arrays;

public class RegistrationPuzzleTest {

    private static final byte[] CHALLENGE = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};

    @Test
    public void countsZeroBits() {
        assertEquals(0, RegistrationPuzzle.countLeadingZeroes(new byte[]{(byte) 0x80}));
        assertEquals(0, RegistrationPuzzle.countLeadingZeroes(new byte[]{(byte) 0xFF, 0}));
        assertEquals(1, RegistrationPuzzle.countLeadingZeroes(new byte[]{0x40}));
        assertEquals(3, RegistrationPuzzle.countLeadingZeroes(new byte[]{0x1F}));
        assertEquals(7, RegistrationPuzzle.countLeadingZeroes(new byte[]{1}));
        assertEquals(8, RegistrationPuzzle.countLeadingZeroes(new byte[]{0, (byte) 0x80}));
        assertEquals(20, RegistrationPuzzle.countLeadingZeroes(new byte[]{0, 0, 0x0F, 0}));
        assertEquals(16, RegistrationPuzzle.countLeadingZeroes(new byte[]{0, 0}));
    }

    @Test
    public void solutionHashStartsWithEnoughZeroBits() throws Exception {
        for (int difficulty = 0; difficulty <= 12; difficulty++) {
            byte[] solution = RegistrationPuzzle.solve(CHALLENGE, difficulty);
            assertNotNull(solution);
            assertEquals(4, solution.length);

            MessageDigest digest = MessageDigest.getInstance("SHA-512");
            digest.update(solution);
            byte[] hash = digest.digest(CHALLENGE);
            final int zeroBits = hash.length * 8 - new BigInteger(1, hash).bitLength();
            assertTrue("difficulty: " + difficulty + " zero bits: " + zeroBits, zeroBits >= difficulty);
        }
    }

    @Test
    public void onlyTheFirst16BytesOfTheChallengeAreUsed() {
        byte[] longer = Arrays.copyOf(CHALLENGE, 20);
        longer[17] = 5;

        assertArrayEquals(RegistrationPuzzle.solve(CHALLENGE, 8), RegistrationPuzzle.solve(longer, 8));
    }
}
