/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Logger;

/**
 * The vectors the search model makes of texts, and the file they are kept in.
 */
final class EmbeddingVectors {

    /**
     * What the vectors of a file were made with. A file of another format is not used.
     *
     * @param name       Name for the logs.
     * @param modelNames The model and everything else that changes the vectors.
     */
    record Format(String name, int version, List<String> modelNames) {
    }

    private EmbeddingVectors() {
    }

    /**
     * @return Vectors by text, empty if the file is missing or of another format.
     */
    static Map<String, float[]> read(File file, Format format) {
        Map<String, float[]> vectors = new HashMap<>();
        try (DataInputStream in = DataFiles.open(file)) {
            if (!isFormat(in, format)) {
                Logger.printInfo(() -> "The " + format.name + " is from another version, rebuilding it");
                return vectors;
            }
            final int count = in.readInt();
            for (int i = 0; i < count; i++) {
                String text = in.readUTF();
                float[] vector = new float[in.readInt()];
                for (int j = 0; j < vector.length; j++) {
                    vector[j] = in.readFloat();
                }
                vectors.put(text, vector);
            }
        } catch (FileNotFoundException ex) {
            Logger.printDebug(() -> "No " + format.name + " yet");
        } catch (IOException ex) {
            Logger.printException(() -> "Could not read the " + format.name + ", rebuilding it", ex);
            vectors.clear();
        }
        return vectors;
    }

    private static boolean isFormat(DataInputStream in, Format format) throws IOException {
        if (in.readInt() != format.version) return false;
        for (String modelName : format.modelNames) {
            if (!modelName.equals(in.readUTF())) return false;
        }
        return true;
    }

    static void write(File file, Format format, Map<String, float[]> vectors) throws IOException {
        DataFiles.write(file, out -> {
            out.writeInt(format.version);
            for (String modelName : format.modelNames) {
                out.writeUTF(modelName);
            }
            out.writeInt(vectors.size());
            for (Map.Entry<String, float[]> entry : vectors.entrySet()) {
                out.writeUTF(entry.getKey());
                float[] vector = entry.getValue();
                out.writeInt(vector.length);
                for (float value : vector) {
                    out.writeFloat(value);
                }
            }
        });
    }

    /**
     * @return The cosine similarity of two vectors of the same length. The vectors of the model
     *         are normalized, so it is the dot product.
     */
    static float similarity(float[] first, float[] second) {
        float dot = 0;
        for (int i = 0; i < first.length; i++) {
            dot += first[i] * second[i];
        }
        return dot;
    }
}
