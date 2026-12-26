/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class LiveCaptionsLines {

    interface Measure {
        float width(String text);
    }

    private static final int MAX_LINES = 2;
    private static final int ALIGN_WINDOW = 24;
    private static final int ALIGN_START_SLACK = 4;
    private static final long WORD_GAP_RESET_MS = 2500L;

    private static final int OP_MATCH = 1;
    private static final int OP_SUB = 2;
    private static final int OP_DEL = 3;
    private static final int OP_INS = 4;

    private final Measure measure;
    private final List<Word> committed = new ArrayList<>();
    private final List<String> prevPartial = new ArrayList<>();
    private final List<List<Word>> lines = new ArrayList<>();
    private final List<Word> lastFinalWords = new ArrayList<>();

    private float maxWidth;
    private long lastWordAddedMs;

    LiveCaptionsLines(Measure measure) {
        this.measure = measure;
    }

    void setWidth(float width) {
        if (width <= 0f || Math.abs(width - maxWidth) < 0.5f) {
            return;
        }
        maxWidth = width;
        rewrapVisible();
    }

    void reset() {
        committed.clear();
        prevPartial.clear();
        lines.clear();
        lastFinalWords.clear();
        lastWordAddedMs = 0L;
    }

    void clearPreviousPartial() {
        prevPartial.clear();
    }

    void endSegment() {
        if (!committed.isEmpty()) {
            lastFinalWords.clear();
            lastFinalWords.addAll(committed);
            committed.clear();
        }
        prevPartial.clear();
    }

    String getLine1() {
        return lines.isEmpty() ? "" : joinLine(lines.get(0));
    }

    String getLine2() {
        return lines.size() < 2 ? "" : joinLine(lines.get(1));
    }

    void keepCurrentSegmentOnly() {
        List<Word> keep = !committed.isEmpty() ? committed : lastFinalWords;
        List<Word> snapshot = new ArrayList<>(keep);
        lines.clear();
        for (Word word : snapshot) {
            appendExistingWord(word);
        }
    }

    void onPartial(String formatted, long nowMs) {
        List<Token> newWords = splitWords(formatted);
        if (newWords.isEmpty()) {
            prevPartial.clear();
            return;
        }
        final int confirmedCount = commonPrefixLength(newWords, prevPartial);
        Alignment alignment = align(newWords);
        int earliestChangedLine = Integer.MAX_VALUE;

        if (!alignment.valid && !committed.isEmpty()) {
            if (confirmedCount >= Math.min(3, committed.size())) {
                replaceSegment(newWords.subList(0, confirmedCount), nowMs);
            }
        } else {
            if (alignment.valid) {
                for (int k = 0; k < alignment.alignedNewIdx.length; k++) {
                    final int newIdx = alignment.alignedNewIdx[k];
                    if (newIdx < 0 || newIdx >= confirmedCount) {
                        continue;
                    }
                    Word word = committed.get(alignment.compStart + k);
                    String updated = newWords.get(newIdx).text;
                    if (!sameWord(word.text, updated)) {
                        final int lineIdx = findLineIndexContaining(word);
                        if (lineIdx >= 0) {
                            word.text = updated;
                            if (lineIdx < earliestChangedLine) {
                                earliestChangedLine = lineIdx;
                            }
                        }
                    }
                }
                if (earliestChangedLine != Integer.MAX_VALUE) {
                    rewrapFromIfNeeded(earliestChangedLine);
                }
            }

            for (int i = alignment.continueIndex; i < confirmedCount; i++) {
                Word word = appendWord(newWords.get(i), nowMs);
                committed.add(word);
            }
        }
        prevPartial.clear();
        for (int i = 0; i < newWords.size(); i++) {
            prevPartial.add(newWords.get(i).text);
        }
    }

    void onFinal(String formatted, long nowMs) {
        List<Token> newWords = splitWords(formatted);
        if (newWords.isEmpty()) {
            committed.clear();
            prevPartial.clear();
            return;
        }
        Alignment alignment = align(newWords);
        int earliestChangedLine = Integer.MAX_VALUE;

        if (!alignment.valid && !committed.isEmpty()) {
            replaceSegment(newWords, nowMs);
        } else {
            if (alignment.valid) {
                final int compStart = alignment.compStart;
                final int compLen = alignment.alignedNewIdx.length;
                Word[] compWords = new Word[compLen];
                for (int k = 0; k < compLen; k++) {
                    compWords[k] = committed.get(compStart + k);
                }

                // 1. In-place replacements and punctuation/case updates.
                for (int k = 0; k < compLen; k++) {
                    final int newIdx = alignment.alignedNewIdx[k];
                    Word word = compWords[k];
                    if (newIdx < 0) {
                        continue;
                    }
                    String updated = newWords.get(newIdx).text;
                    final boolean same = sameWord(word.text, updated);
                    if (!same) {
                        final int lineIdx = findLineIndexContaining(word);
                        if (lineIdx >= 0) {
                            word.text = updated;
                            if (lineIdx < earliestChangedLine) {
                                earliestChangedLine = lineIdx;
                            }
                        }
                    } else if (!word.text.equals(updated)) {
                        final int lineIdx = findLineIndexContaining(word);
                        if (lineIdx >= 0) {
                            List<Word> line = lines.get(lineIdx);
                            String oldText = word.text;
                            word.text = updated;
                            if (maxWidth > 0f && measure.width(joinLine(line)) > maxWidth) {
                                word.text = oldText;
                            }
                        }
                    }
                }

                // 2. Insert new words lying between two aligned committed words, and remove deleted visible words.
                List<Word> newCommittedTail = new ArrayList<>(compLen + 4);
                int prevAlignedK = -1;
                for (int k = 0; k < compLen; k++) {
                    final int newIdx = alignment.alignedNewIdx[k];
                    if (newIdx < 0) {
                        final int lineIdx = findLineIndexContaining(compWords[k]);
                        if (lineIdx >= 0) {
                            lines.get(lineIdx).remove(compWords[k]);
                            if (lineIdx < earliestChangedLine) {
                                earliestChangedLine = lineIdx;
                            }
                        }
                        continue;
                    }

                    if (prevAlignedK >= 0) {
                        final int gapStart = alignment.alignedNewIdx[prevAlignedK] + 1;
                        final int gapEnd = newIdx;
                        if (gapStart < gapEnd) {
                            final int anchorLineIdx = findLineIndexContaining(compWords[k]);
                            final int prevLineIdx = findLineIndexContaining(compWords[prevAlignedK]);
                            final boolean visibleGap = anchorLineIdx >= 0 || prevLineIdx >= 0;
                            if (visibleGap) {
                                for (int g = gapStart; g < gapEnd; g++) {
                                    Token tok = newWords.get(g);
                                    Word inserted = new Word(tok.text, tok.spaceBefore);
                                    final int targetLineIdx = findLineIndexContaining(compWords[k]);
                                    if (targetLineIdx >= 0) {
                                        List<Word> line = lines.get(targetLineIdx);
                                        final int pos = line.indexOf(compWords[k]);
                                        line.add(pos, inserted);
                                        if (targetLineIdx < earliestChangedLine) {
                                            earliestChangedLine = targetLineIdx;
                                        }
                                    } else {
                                        final int pIdx = findLineIndexContaining(compWords[prevAlignedK]);
                                        if (pIdx >= 0) {
                                            List<Word> line = lines.get(pIdx);
                                            final int pos = line.indexOf(compWords[prevAlignedK]);
                                            line.add(pos + 1 + (g - gapStart), inserted);
                                            if (pIdx < earliestChangedLine) {
                                                earliestChangedLine = pIdx;
                                            }
                                        }
                                    }
                                    newCommittedTail.add(inserted);
                                }
                            } else {
                                for (int g = gapStart; g < gapEnd; g++) {
                                    Token tok = newWords.get(g);
                                    newCommittedTail.add(new Word(tok.text, tok.spaceBefore));
                                }
                            }
                        }
                    }

                    newCommittedTail.add(compWords[k]);
                    prevAlignedK = k;
                }

                // Rebuild committed tail to reflect replacements, removals, and insertions.
                while (committed.size() > compStart) {
                    committed.remove(committed.size() - 1);
                }
                committed.addAll(newCommittedTail);

                if (earliestChangedLine != Integer.MAX_VALUE) {
                    rewrapFromIfNeeded(earliestChangedLine);
                }
            }

            for (int i = alignment.continueIndex; i < newWords.size(); i++) {
                Word word = appendWord(newWords.get(i), nowMs);
                committed.add(word);
            }
        }
        lastFinalWords.clear();
        lastFinalWords.addAll(committed);
        committed.clear();
        prevPartial.clear();
    }

    private void replaceSegment(List<Token> words, long nowMs) {
        for (int i = 0; i < committed.size(); i++) {
            final int lineIdx = findLineIndexContaining(committed.get(i));
            if (lineIdx >= 0) {
                lines.get(lineIdx).remove(committed.get(i));
            }
        }
        for (int i = lines.size() - 1; i >= 0; i--) {
            if (lines.get(i).isEmpty()) {
                lines.remove(i);
            }
        }
        committed.clear();
        for (int i = 0; i < words.size(); i++) {
            committed.add(appendWord(words.get(i), nowMs));
        }
    }

    private Alignment align(List<Token> newWords) {
        final int n = committed.size();
        if (n == 0) {
            return new Alignment(0, 0, new int[0], false);
        }
        final int compLen = Math.min(ALIGN_WINDOW, n);
        final int compStart = n - compLen;
        final int newStart = Math.max(0, compStart - ALIGN_START_SLACK);
        final int newLen = newWords.size() - newStart;
        if (newLen <= 0) {
            return new Alignment(n, compStart, new int[compLen], false);
        }

        int[][] dp = new int[compLen + 1][newLen + 1];
        byte[][] op = new byte[compLen + 1][newLen + 1];
        for (int i = 1; i <= compLen; i++) {
            dp[i][0] = i;
            op[i][0] = OP_DEL;
        }
        for (int i = 1; i <= compLen; i++) {
            String cText = committed.get(compStart + i - 1).text;
            for (int j = 1; j <= newLen; j++) {
                final boolean isMatch = sameWord(cText, newWords.get(newStart + j - 1).text);
                int bestCost = dp[i - 1][j - 1] + (isMatch ? 0 : 1);
                byte bestOp = (byte) (isMatch ? OP_MATCH : OP_SUB);

                final int delCost = dp[i - 1][j] + 1;
                if (delCost < bestCost) {
                    bestCost = delCost;
                    bestOp = OP_DEL;
                }
                final int insCost = dp[i][j - 1] + 1;
                if (insCost < bestCost) {
                    bestCost = insCost;
                    bestOp = OP_INS;
                }
                dp[i][j] = bestCost;
                op[i][j] = bestOp;
            }
        }

        int bestJ = 0;
        int bestCost = Integer.MAX_VALUE;
        int bestDist = Integer.MAX_VALUE;
        for (int j = 0; j <= newLen; j++) {
            final int cost = dp[compLen][j];
            final int dist = Math.abs((newStart + j) - n);
            if (cost < bestCost || (cost == bestCost && dist < bestDist)) {
                bestCost = cost;
                bestDist = dist;
                bestJ = j;
            }
        }

        int[] alignedNewIdx = new int[compLen];
        for (int k = 0; k < compLen; k++) {
            alignedNewIdx[k] = -1;
        }
        int i = compLen;
        int j = bestJ;
        int alignedCount = 0;
        while (i > 0) {
            final byte code = op[i][j];
            if (code == OP_MATCH || code == OP_SUB) {
                alignedNewIdx[i - 1] = newStart + j - 1;
                alignedCount++;
                i--;
                j--;
            } else if (code == OP_DEL) {
                i--;
            } else if (code == OP_INS) {
                j--;
            } else {
                break;
            }
        }

        if (alignedCount == 0 || bestCost * 2 > compLen) {
            return new Alignment(n, compStart, alignedNewIdx, false);
        }

        int continueIndex = n;
        for (int k = compLen - 1; k >= 0; k--) {
            if (alignedNewIdx[k] >= 0) {
                continueIndex = alignedNewIdx[k] + 1;
                break;
            }
        }
        return new Alignment(continueIndex, compStart, alignedNewIdx, true);
    }

    private int findLineIndexContaining(Word target) {
        for (int i = 0; i < lines.size(); i++) {
            List<Word> line = lines.get(i);
            for (int j = 0; j < line.size(); j++) {
                if (line.get(j) == target) {
                    return i;
                }
            }
        }
        return -1;
    }

    private void rewrapFromIfNeeded(int startLine) {
        for (int i = lines.size() - 1; i >= startLine; i--) {
            if (lines.get(i).isEmpty()) {
                lines.remove(i);
            }
        }
        if (startLine >= lines.size()) {
            return;
        }
        boolean needsRewrap = false;
        if (maxWidth > 0f) {
            for (int i = startLine; i < lines.size(); i++) {
                if (measure.width(joinLine(lines.get(i))) > maxWidth) {
                    needsRewrap = true;
                    break;
                }
            }
        }
        if (!needsRewrap) {
            return;
        }
        List<Word> tail = new ArrayList<>();
        for (int i = startLine; i < lines.size(); i++) {
            tail.addAll(lines.get(i));
        }
        while (lines.size() > startLine) {
            lines.remove(lines.size() - 1);
        }
        if (tail.isEmpty()) {
            return;
        }
        List<Word> first = new ArrayList<>();
        first.add(tail.get(0));
        lines.add(first);
        for (int i = 1; i < tail.size(); i++) {
            appendExistingWord(tail.get(i));
        }
        while (lines.size() > MAX_LINES) {
            lines.remove(0);
        }
    }

    private Word appendWord(Token token, long nowMs) {
        if (lastWordAddedMs > 0L && nowMs - lastWordAddedMs > WORD_GAP_RESET_MS) {
            lines.clear();
        }
        lastWordAddedMs = nowMs;
        Word word = new Word(token.text, token.spaceBefore);
        appendExistingWord(word);
        return word;
    }

    private void appendExistingWord(Word word) {
        if (lines.isEmpty()) {
            List<Word> first = new ArrayList<>();
            first.add(word);
            lines.add(first);
            return;
        }
        List<Word> lastLine = lines.get(lines.size() - 1);
        String candidate = joinLine(lastLine) + (word.spaceBefore ? " " : "") + word.text;
        if (maxWidth <= 0f || measure.width(candidate) <= maxWidth) {
            lastLine.add(word);
            return;
        }
        List<Word> nextLine = new ArrayList<>();
        nextLine.add(word);
        lines.add(nextLine);
        while (lines.size() > MAX_LINES) {
            lines.remove(0);
        }
    }

    private void rewrapVisible() {
        if (lines.isEmpty()) {
            return;
        }
        List<Word> visible = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            visible.addAll(lines.get(i));
        }
        lines.clear();
        for (int i = 0; i < visible.size(); i++) {
            appendExistingWord(visible.get(i));
        }
    }

    private static int commonPrefixLength(List<Token> a, List<String> b) {
        final int limit = Math.min(a.size(), b.size());
        int i = 0;
        while (i < limit && sameWord(a.get(i).text, b.get(i))) {
            i++;
        }
        return i;
    }

    private static List<Token> splitWords(String text) {
        List<Token> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        final int len = text.length();
        int i = 0;
        while (i < len) {
            while (i < len && Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            final int start = i;
            while (i < len && !Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            if (start < i) {
                String chunk = text.substring(start, i);
                final boolean spaceBefore = !result.isEmpty() || !isSpacelessScript(chunk.codePointAt(0));
                splitChunk(chunk, spaceBefore, result);
            }
        }
        return result;
    }

    private static void splitChunk(String chunk, boolean spaceBeforeChunk, List<Token> out) {
        if (!containsSpacelessScript(chunk)) {
            out.add(new Token(chunk, spaceBeforeChunk));
            return;
        }
        final int startCount = out.size();
        BreakIterator it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(chunk);
        int start = it.first();
        for (int end = it.next(); end != BreakIterator.DONE; start = end, end = it.next()) {
            String cluster = chunk.substring(start, end);
            final boolean firstInChunk = out.size() == startCount;
            if (!firstInChunk && isAllPunctuation(cluster)) {
                final int lastIdx = out.size() - 1;
                Token prev = out.get(lastIdx);
                out.set(lastIdx, new Token(prev.text + cluster, prev.spaceBefore));
                continue;
            }
            final boolean isSpaceless = isSpacelessCluster(cluster);
            if (!firstInChunk && !isSpaceless && !isSpacelessCluster(out.get(out.size() - 1).text)) {
                final int lastIdx = out.size() - 1;
                Token prev = out.get(lastIdx);
                out.set(lastIdx, new Token(prev.text + cluster, prev.spaceBefore));
                continue;
            }
            out.add(new Token(cluster, firstInChunk && spaceBeforeChunk));
        }
    }

    private static boolean containsSpacelessScript(String text) {
        final int len = text.length();
        for (int i = 0; i < len; ) {
            final int cp = text.codePointAt(i);
            if (isSpacelessScript(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static boolean isSpacelessCluster(String cluster) {
        final int len = cluster.length();
        for (int i = 0; i < len; ) {
            final int cp = cluster.codePointAt(i);
            if (isSpacelessScript(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static boolean isSpacelessScript(int cp) {
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.THAI;
    }

    private static boolean isAllPunctuation(String text) {
        final int len = text.length();
        if (len == 0) {
            return false;
        }
        for (int i = 0; i < len; ) {
            final int cp = text.codePointAt(i);
            final int type = Character.getType(cp);
            final boolean punct = type == Character.CONNECTOR_PUNCTUATION
                    || type == Character.DASH_PUNCTUATION
                    || type == Character.START_PUNCTUATION
                    || type == Character.END_PUNCTUATION
                    || type == Character.INITIAL_QUOTE_PUNCTUATION
                    || type == Character.FINAL_QUOTE_PUNCTUATION
                    || type == Character.OTHER_PUNCTUATION;
            if (!punct) {
                return false;
            }
            i += Character.charCount(cp);
        }
        return true;
    }

    private static boolean sameWord(String a, String b) {
        return normalizeWord(a).equals(normalizeWord(b));
    }

    private static String normalizeWord(String word) {
        StringBuilder sb = new StringBuilder(word.length());
        final int len = word.length();
        for (int i = 0; i < len; ) {
            final int cp = word.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                sb.appendCodePoint(Character.toLowerCase(cp));
            }
            i += Character.charCount(cp);
        }
        if (sb.length() == 0) {
            return word.toLowerCase(Locale.ROOT);
        }
        return sb.toString();
    }

    private static String joinLine(List<Word> line) {
        if (line.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < line.size(); i++) {
            Word w = line.get(i);
            if (i > 0 && w.spaceBefore) {
                sb.append(' ');
            }
            sb.append(w.text);
        }
        return sb.toString();
    }

    private static final class Token {
        final String text;
        final boolean spaceBefore;

        Token(String text, boolean spaceBefore) {
            this.text = text;
            this.spaceBefore = spaceBefore;
        }
    }

    private static final class Word {
        String text;
        final boolean spaceBefore;

        Word(String text, boolean spaceBefore) {
            this.text = text;
            this.spaceBefore = spaceBefore;
        }
    }

    private static final class Alignment {
        final int continueIndex;
        final int compStart;
        final int[] alignedNewIdx;
        final boolean valid;

        Alignment(int continueIndex, int compStart, int[] alignedNewIdx, boolean valid) {
            this.continueIndex = continueIndex;
            this.compStart = compStart;
            this.alignedNewIdx = alignedNewIdx;
            this.valid = valid;
        }
    }
}
