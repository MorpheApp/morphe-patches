/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/**
 * Aligns the reading of a whole line to the timed slots of the line, with the least total cost.
 *
 * <p>One token of the reading can cover several slots, such as {@code "Toomawari"} for two kanji and
 * one hiragana, and is then split between them. Several tokens can also share one slot.
 * Subclasses decide what each of these costs, and how a token is split.
 */
public abstract class ReadingSlotAligner {

    /**
     * The part of the reading that belongs to one slot.
     */
    public record AlignedChunk(String text, boolean trailingSpace) {
    }

    private static final double UNREACHABLE_COST = 1e12;

    protected final String[] tokens;
    /**
     * The number of characters each readable slot counts as.
     */
    protected final int[] slotUnits;

    private final String[] ownWords;
    private final boolean[] isLatinWord;
    @Nullable
    private final List<String> guides;
    private final boolean[] tokenHasSpaceAfter;
    /**
     * Index into {@link #ownWords} of each slot that is not only punctuation.
     */
    private final int[] readableSlots;
    private final int[][] editBuffers = new int[2][64];

    /**
     * @param guides     The expected reading of each slot, where one is known.
     * @param isReadable If a slot has a reading, and is not only punctuation.
     */
    protected ReadingSlotAligner(String reading, String[] ownWords, boolean[] isLatinWord,
                                 @Nullable List<String> guides, Predicate<String> isReadable) {
        this.ownWords = ownWords;
        this.isLatinWord = isLatinWord;
        this.guides = guides;

        int[][] tokenRanges = LocalRomanizer.readingTokens(reading);
        tokens = new String[tokenRanges.length];
        tokenHasSpaceAfter = new boolean[tokenRanges.length];
        for (int t = 0; t < tokenRanges.length; t++) {
            final int end = tokenRanges[t][1];
            tokens[t] = reading.substring(tokenRanges[t][0], end);
            tokenHasSpaceAfter[t] = t < tokenRanges.length - 1
                    && end < reading.length()
                    && Character.isWhitespace(reading.charAt(end));
        }

        int[] slots = new int[ownWords.length];
        int count = 0;
        for (int i = 0; i < ownWords.length; i++) {
            if (ownWords[i] != null && isReadable.test(ownWords[i])) {
                slots[count++] = i;
            }
        }
        readableSlots = Arrays.copyOf(slots, count);
        slotUnits = new int[count];
    }

    /**
     * @return The most readable slots the token can cover, if they end before {@code slotEnd}.
     */
    protected abstract int maxSlotsOfToken(int token, int slotEnd);

    /**
     * @param units The sum of {@link #slotUnits} of the slots.
     * @return The cost of the token covering the readable slots from {@code slotStart} to before {@code slotEnd}.
     */
    protected abstract double costOfToken(int token, int slotStart, int slotEnd, int units);

    /**
     * @return The most tokens that can share the readable slot.
     */
    protected abstract int maxTokensOfSlot(int slot);

    /**
     * @return The cost of the tokens from {@code tokenStart} to before {@code tokenEnd} sharing the readable slot.
     */
    protected abstract double costOfSharedSlot(int tokenStart, int tokenEnd, int slot);

    /**
     * @return The guide of a slot that has none.
     */
    protected abstract String fallbackGuide(String word);

    /**
     * @param words      The text of each slot the token covers.
     * @param slotGuides The guide of each slot.
     * @return The part of the token for each slot.
     */
    protected abstract List<String> splitToken(String token, String[] words, List<String> slotGuides);

    protected final int readableSlotCount() {
        return readableSlots.length;
    }

    protected final String readableWord(int slot) {
        return ownWords[readableSlots[slot]];
    }

    protected final boolean isLatinSlot(int slot) {
        return isLatinWord[readableSlots[slot]];
    }

    /**
     * @return The guide the caller has for the slot, or an empty text.
     */
    protected final String readableGuide(int slot) {
        final int index = readableSlots[slot];
        String guide = guides != null && index < guides.size() ? guides.get(index) : null;
        return guide == null ? "" : guide;
    }

    /**
     * @return If there is something to align.
     */
    protected final boolean canAlign() {
        return tokens.length > 0 && readableSlots.length > 0;
    }

    /**
     * @return One chunk per slot, or null if the reading cannot be aligned.
     */
    @Nullable
    protected final AlignedChunk[] align() {
        final int tokenCount = tokens.length;
        final int slotCount = readableSlots.length;

        // Index [t][s] is the least cost to align the first t tokens to the first s readable slots,
        // and the token and slot where the last group of that alignment starts.
        double[][] costs = new double[tokenCount + 1][slotCount + 1];
        int[][] groupTokens = new int[tokenCount + 1][slotCount + 1];
        int[][] groupSlots = new int[tokenCount + 1][slotCount + 1];
        for (int t = 0; t <= tokenCount; t++) {
            for (int s = 0; s <= slotCount; s++) {
                costs[t][s] = UNREACHABLE_COST;
            }
        }
        costs[0][0] = 0;

        for (int t = 1; t <= tokenCount; t++) {
            for (int s = 1; s <= slotCount; s++) {
                // The last token covers one or more slots.
                final int maxSlots = Math.min(s, maxSlotsOfToken(t - 1, s));
                int units = 0;
                for (int count = 1; count <= maxSlots; count++) {
                    final int slotStart = s - count;
                    if (isUnreachable(costs[t - 1][slotStart])) continue;
                    units += slotUnits[slotStart];
                    final double cost = costs[t - 1][slotStart] + costOfToken(t - 1, slotStart, s, units);
                    if (cost < costs[t][s]) {
                        costs[t][s] = cost;
                        groupTokens[t][s] = t - 1;
                        groupSlots[t][s] = slotStart;
                    }
                }

                // Or the last tokens share one slot.
                final int maxTokens = Math.min(t, maxTokensOfSlot(s - 1));
                for (int count = 2; count <= maxTokens; count++) {
                    final int tokenStart = t - count;
                    if (isUnreachable(costs[tokenStart][s - 1])) continue;
                    final double cost = costs[tokenStart][s - 1] + costOfSharedSlot(tokenStart, t, s - 1);
                    if (cost < costs[t][s]) {
                        costs[t][s] = cost;
                        groupTokens[t][s] = tokenStart;
                        groupSlots[t][s] = s - 1;
                    }
                }
            }
        }

        if (isUnreachable(costs[tokenCount][slotCount])) {
            return null;
        }

        AlignedChunk[] chunks = createEmptyChunks();
        int t = tokenCount;
        int s = slotCount;
        while (t > 0 && s > 0) {
            final int tokenStart = groupTokens[t][s];
            final int slotStart = groupSlots[t][s];
            distribute(chunks, tokenStart, t, slotStart, s);
            t = tokenStart;
            s = slotStart;
        }
        return chunks;
    }

    /**
     * @return One chunk per slot, with the first token split between all the slots.
     */
    protected final AlignedChunk[] alignSingleToken() {
        AlignedChunk[] chunks = createEmptyChunks();
        distribute(chunks, 0, 1, 0, readableSlots.length);
        return chunks;
    }

    private static boolean isUnreachable(double cost) {
        return cost >= UNREACHABLE_COST * 0.5;
    }

    private AlignedChunk[] createEmptyChunks() {
        AlignedChunk[] chunks = new AlignedChunk[ownWords.length];
        for (int i = 0; i < chunks.length; i++) {
            chunks[i] = new AlignedChunk("", false);
        }
        return chunks;
    }

    /**
     * Fills the chunks of a group, which is either one token or one slot.
     */
    private void distribute(AlignedChunk[] chunks, int tokenStart, int tokenEnd, int slotStart, int slotEnd) {
        final boolean endsWithSpace = tokenHasSpaceAfter[tokenEnd - 1];
        final int slotCount = slotEnd - slotStart;
        if (slotCount == 1) {
            if (!isLatinSlot(slotStart)) {
                StringBuilder joined = new StringBuilder();
                for (int t = tokenStart; t < tokenEnd; t++) {
                    if (t > tokenStart) joined.append(' ');
                    joined.append(tokens[t]);
                }
                chunks[readableSlots[slotStart]] = new AlignedChunk(joined.toString(), endsWithSpace);
            }
            return;
        }

        String[] words = new String[slotCount];
        List<String> slotGuides = new ArrayList<>(slotCount);
        for (int i = 0; i < slotCount; i++) {
            words[i] = readableWord(slotStart + i);
            String guide = readableGuide(slotStart + i);
            slotGuides.add(guide.isEmpty() ? fallbackGuide(words[i]) : guide);
        }

        List<String> pieces = splitToken(tokens[tokenStart], words, slotGuides);
        int lastNonEmpty = -1;
        for (int i = 0; i < slotCount; i++) {
            final int index = readableSlots[slotStart + i];
            String piece = !isLatinWord[index] && i < pieces.size() ? pieces.get(i) : "";
            if (!piece.isEmpty()) {
                lastNonEmpty = index;
            }
            chunks[index] = new AlignedChunk(piece, false);
        }
        if (endsWithSpace && lastNonEmpty >= 0) {
            chunks[lastNonEmpty] = new AlignedChunk(chunks[lastNonEmpty].text(), true);
        }
    }

    /**
     * @param emptyWeight      Cost of each character if the other text is empty.
     * @param lengthDiffWeight Added cost of each character one text is longer.
     */
    protected final double levenshteinCost(String a, String b, double emptyWeight, double lengthDiffWeight) {
        return levenshteinCost(a, b, editBuffers, emptyWeight, lengthDiffWeight);
    }

    /**
     * @param buffers          Two rows that are reused, and replaced if they are too short.
     * @param emptyWeight      Cost of each character if the other text is empty.
     * @param lengthDiffWeight Added cost of each character one text is longer.
     */
    static double levenshteinCost(String a, String b, int[][] buffers, double emptyWeight, double lengthDiffWeight) {
        if (a.equals(b)) return 0;
        final int lengthA = a.length();
        final int lengthB = b.length();
        if (lengthA == 0) return lengthB * emptyWeight;
        if (lengthB == 0) return lengthA * emptyWeight;
        if (buffers[0].length <= lengthB) {
            buffers[0] = new int[lengthB + 1];
            buffers[1] = new int[lengthB + 1];
        }
        int[] previous = buffers[0];
        int[] current = buffers[1];
        for (int j = 0; j <= lengthB; j++) previous[j] = j;
        for (int i = 1; i <= lengthA; i++) {
            final char charA = a.charAt(i - 1);
            current[0] = i;
            for (int j = 1; j <= lengthB; j++) {
                final int substitution = charA == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1),
                        previous[j - 1] + substitution);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[lengthB] + Math.abs(lengthA - lengthB) * lengthDiffWeight;
    }
}
