/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Builds a tiny {@link KuromojiDictionary} without downloading upstream IPADIC files.
 */
final class SyntheticKuromojiDictionary {

    private SyntheticKuromojiDictionary() {
    }

    record TestLexeme(
            String surface,
            short leftId,
            short rightId,
            short cost,
            String pos,
            String posDetail1,
            String basicForm,
            String reading,
            String pronunciation) {
    }

    static KuromojiDictionary build(List<TestLexeme> lexemes) throws IOException {
        // Build a simple uncompressed byte-trie mapped into Double-Array (base/check).
        final class TrieNode {
            final int[] children = new int[256];
            int terminalTrieId = -1;

            TrieNode() {
                Arrays.fill(children, -1);
            }
        }
        List<TrieNode> nodes = new ArrayList<>();
        nodes.add(new TrieNode());

        List<String> uniqueSurfaces = new ArrayList<>();
        List<List<Integer>> surfaceToTokenInfoOffsets = new ArrayList<>();

        ByteArrayOutputStream tidOut = new ByteArrayOutputStream();
        ByteArrayOutputStream tidPosOut = new ByteArrayOutputStream();

        for (TestLexeme lex : lexemes) {
            int surfIdx = uniqueSurfaces.indexOf(lex.surface());
            if (surfIdx < 0) {
                surfIdx = uniqueSurfaces.size();
                uniqueSurfaces.add(lex.surface());
                surfaceToTokenInfoOffsets.add(new ArrayList<>());

                byte[] utf8 = lex.surface().getBytes(StandardCharsets.UTF_8);
                int cur = 0;
                for (byte b : utf8) {
                    int code = b & 0xFF;
                    int next = nodes.get(cur).children[code];
                    if (next < 0) {
                        next = nodes.size();
                        nodes.add(new TrieNode());
                        nodes.get(cur).children[code] = next;
                    }
                    cur = next;
                }
                nodes.get(cur).terminalTrieId = surfIdx;
            }

            int posOffset = tidPosOut.size();
            String featureLine = lex.surface() + "," + lex.pos() + "," + lex.posDetail1()
                    + ",*,*,*,*," + lex.basicForm() + "," + lex.reading() + "," + lex.pronunciation();
            tidPosOut.write(featureLine.getBytes(StandardCharsets.UTF_8));
            tidPosOut.write(0);

            int tokenInfoOffset = tidOut.size();
            ByteBuffer entry = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN);
            entry.putShort(lex.leftId());
            entry.putShort(lex.rightId());
            entry.putShort(lex.cost());
            entry.putInt(posOffset);
            tidOut.write(entry.array());
            surfaceToTokenInfoOffsets.get(surfIdx).add(tokenInfoOffset);
        }

        // Convert tree into Double-Array (base/check) using kuromoji's exact convention:
        // traverse(parent, code): child = base[parent] + code, check[child] == parent.
        // Terminal at code == 0: base[termChild] = -trieId - 1, check[termChild] == parent.
        int[] baseArr = new int[4096];
        int[] checkArr = new int[4096];
        boolean[] used = new boolean[4096];
        Arrays.fill(checkArr, -1);
        used[0] = true;
        checkArr[0] = 0;

        int[] nodeSlot = new int[nodes.size()];
        nodeSlot[0] = 0;

        // BFS placement
        int[] queue = new int[nodes.size()];
        int qHead = 0;
        int qTail = 0;
        queue[qTail++] = 0;

        while (qHead < qTail) {
            int treeIdx = queue[qHead++];
            TrieNode tn = nodes.get(treeIdx);
            int daParent = nodeSlot[treeIdx];

            List<Integer> codes = new ArrayList<>();
            if (tn.terminalTrieId >= 0) {
                codes.add(0);
            }
            for (int c = 1; c < 256; c++) {
                if (tn.children[c] >= 0) {
                    codes.add(c);
                }
            }
            if (codes.isEmpty()) continue;

            int bVal = 1;
            searchBase:
            while (true) {
                int maxChild = bVal + codes.get(codes.size() - 1);
                if (maxChild >= used.length) {
                    int newLen = Math.max(used.length * 2, maxChild + 512);
                    baseArr = Arrays.copyOf(baseArr, newLen);
                    int oldLen = checkArr.length;
                    checkArr = Arrays.copyOf(checkArr, newLen);
                    Arrays.fill(checkArr, oldLen, newLen, -1);
                    used = Arrays.copyOf(used, newLen);
                }
                for (int code : codes) {
                    if (used[bVal + code]) {
                        bVal++;
                        continue searchBase;
                    }
                }
                break;
            }

            baseArr[daParent] = bVal;
            for (int code : codes) {
                int childSlot = bVal + code;
                used[childSlot] = true;
                checkArr[childSlot] = daParent;
                if (code == 0) {
                    baseArr[childSlot] = -tn.terminalTrieId - 1;
                } else {
                    int childTreeIdx = tn.children[code];
                    nodeSlot[childTreeIdx] = childSlot;
                    queue[qTail++] = childTreeIdx;
                }
            }
        }

        ByteBuffer baseBuf = ByteBuffer.allocate(baseArr.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer checkBuf = ByteBuffer.allocate(checkArr.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < baseArr.length; i++) {
            baseBuf.putInt(baseArr[i]);
            checkBuf.putInt(checkArr[i]);
        }

        // tid_map.dat
        ByteArrayOutputStream tidMapOut = new ByteArrayOutputStream();
        ByteBuffer u32 = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        u32.putInt(0, uniqueSurfaces.size());
        tidMapOut.write(u32.array());
        for (int i = 0; i < uniqueSurfaces.size(); i++) {
            List<Integer> vals = surfaceToTokenInfoOffsets.get(i);
            u32.putInt(0, i);
            tidMapOut.write(u32.array());
            u32.putInt(0, vals.size());
            tidMapOut.write(u32.array());
            for (int v : vals) {
                u32.putInt(0, v);
                tidMapOut.write(u32.array());
            }
        }

        // cc.dat (4x4 zero connection matrix)
        ByteBuffer ccBuf = ByteBuffer.allocate((2 + 16) * 2).order(ByteOrder.LITTLE_ENDIAN);
        ccBuf.putShort((short) 4);
        ccBuf.putShort((short) 4);

        // Minimal unknown dictionary (0: DEFAULT, 1: HIRAGANA, 2: KATAKANA, 3: KANJI, 4: ALPHA)
        String[] classes = {"DEFAULT", "HIRAGANA", "KATAKANA", "KANJI", "ALPHA"};
        boolean[] grouping = {true, false, true, false, true};
        ByteArrayOutputStream invokeOut = new ByteArrayOutputStream();
        ByteArrayOutputStream unkOut = new ByteArrayOutputStream();
        ByteArrayOutputStream unkPosOut = new ByteArrayOutputStream();
        ByteArrayOutputStream unkMapOut = new ByteArrayOutputStream();
        u32.putInt(0, classes.length);
        unkMapOut.write(u32.array());
        for (int c = 0; c < classes.length; c++) {
            invokeOut.write(0);
            invokeOut.write(grouping[c] ? 1 : 0);
            u32.putInt(0, 0);
            invokeOut.write(u32.array());
            invokeOut.write(classes[c].getBytes(StandardCharsets.UTF_8));
            invokeOut.write(0);

            int unkPosOff = unkPosOut.size();
            String unkLine = classes[c] + ",名詞,一般,*,*,*,*,*";
            unkPosOut.write(unkLine.getBytes(StandardCharsets.UTF_8));
            unkPosOut.write(0);

            int unkOff = unkOut.size();
            ByteBuffer unkEntry = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN);
            unkEntry.putShort((short) 0);
            unkEntry.putShort((short) 0);
            unkEntry.putShort((short) 8000);
            unkEntry.putInt(unkPosOff);
            unkOut.write(unkEntry.array());

            u32.putInt(0, c);
            unkMapOut.write(u32.array());
            u32.putInt(0, 1);
            unkMapOut.write(u32.array());
            u32.putInt(0, unkOff);
            unkMapOut.write(u32.array());
        }

        byte[] unkChar = new byte[65536];
        for (int cp = 0; cp < 65536; cp++) {
            char ch = (char) cp;
            if (ch >= 'ぁ' && ch <= 'ゖ') unkChar[cp] = 1;
            else if ((ch >= 'ァ' && ch <= 'ヺ') || ch == 'ー') unkChar[cp] = 2;
            else if (ScriptDetector.isHan(ch)) unkChar[cp] = 3;
            else if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) unkChar[cp] = 4;
            else unkChar[cp] = 0;
        }
        byte[] unkCompat = new byte[65536 * 4];

        byte[][] sections = {
                baseBuf.array(),
                checkBuf.array(),
                tidOut.toByteArray(),
                tidPosOut.toByteArray(),
                tidMapOut.toByteArray(),
                ccBuf.array(),
                unkOut.toByteArray(),
                unkPosOut.toByteArray(),
                unkMapOut.toByteArray(),
                unkChar,
                unkCompat,
                invokeOut.toByteArray()
        };
        Path directory = Files.createTempDirectory("kuromoji_synth");
        File[] files = new File[sections.length];
        for (int i = 0; i < sections.length; i++) {
            files[i] = Files.write(directory.resolve(i + ".dat"), sections[i]).toFile();
        }
        File packed = directory.resolve("packed.bin").toFile();
        try {
            KuromojiDictionary.writePackedFromFiles(packed, files);
            // Not mapped from the file, as Windows cannot delete a mapped file.
            return KuromojiDictionary.fromBuffer(ByteBuffer.wrap(Files.readAllBytes(packed.toPath())));
        } finally {
            for (File file : files) {
                Files.delete(file.toPath());
            }
            Files.delete(packed.toPath());
            Files.delete(directory);
        }
    }
}
