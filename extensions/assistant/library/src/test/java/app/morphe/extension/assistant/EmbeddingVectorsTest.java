/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import app.morphe.extension.assistant.EmbeddingVectors.Format;
import app.morphe.extension.shared.TestEnvironment;

public class EmbeddingVectorsTest {

    private static final Format FORMAT = new Format("test index", 2, List.of("model", "prefix"));
    private static final Map<String, float[]> VECTORS = Map.of(
            "first", new float[]{0.5f, -1, 0},
            "second", new float[0]);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private File writeFile() throws IOException {
        File file = new File(folder.getRoot(), "index.bin");
        EmbeddingVectors.write(file, FORMAT, VECTORS);
        return file;
    }

    @Test
    public void writtenVectorsAreRead() throws IOException {
        Map<String, float[]> vectors = EmbeddingVectors.read(writeFile(), FORMAT);
        assertEquals(VECTORS.keySet(), vectors.keySet());
        VECTORS.forEach((text, vector) -> assertArrayEquals(vector, vectors.get(text), 0));
        assertEquals("No partial file is left", 1, folder.getRoot().list().length);
    }

    @Test
    public void vectorsOfAnotherFormatAreNotUsed() throws IOException {
        File file = writeFile();
        assertTrue(EmbeddingVectors.read(file, new Format("test index", 1, List.of("model", "prefix"))).isEmpty());
        assertTrue(EmbeddingVectors.read(file, new Format("test index", 2, List.of("other", "prefix"))).isEmpty());
        assertTrue(EmbeddingVectors.read(file, new Format("test index", 2, List.of("model", "other"))).isEmpty());
    }

    @Test
    public void missingAndCutOffFilesHaveNoVectors() throws IOException {
        assertTrue(EmbeddingVectors.read(new File(folder.getRoot(), "missing.bin"), FORMAT).isEmpty());

        File file = writeFile();
        byte[] content = Files.readAllBytes(file.toPath());
        Files.write(file.toPath(), Arrays.copyOf(content, content.length - 1));
        assertTrue(EmbeddingVectors.read(file, FORMAT).isEmpty());
    }

    @Test
    public void failedWriteKeepsTheOldFile() throws IOException {
        File file = writeFile();
        boolean failed = false;
        try {
            DataFiles.write(file, out -> {
                out.writeInt(1);
                throw new IOException("Disk is full");
            });
        } catch (IOException ex) {
            failed = true;
        }
        assertTrue(failed);
        assertFalse(EmbeddingVectors.read(file, FORMAT).isEmpty());
    }

    @Test
    public void similarityOfNormalizedVectors() {
        assertEquals(1, EmbeddingVectors.similarity(new float[]{0.6f, 0.8f}, new float[]{0.6f, 0.8f}), 0.0001f);
        assertEquals(0, EmbeddingVectors.similarity(new float[]{1, 0}, new float[]{0, 1}), 0);
        assertEquals(-1, EmbeddingVectors.similarity(new float[]{1, 0}, new float[]{-1, 0}), 0);
    }
}
