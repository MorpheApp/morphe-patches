package app.morphe.extension.music.patches.lyrics.storage;

import android.content.Context;
import android.net.Uri;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

public final class ImportedLyricsStore {

    private static final String DIR_IMPORTED = "imported";
    public static final String PROVIDER_NAME = "Local TTML";

    private ImportedLyricsStore() {}

    @Nullable
    public static Lyrics importFromUri(String videoId, Uri uri) {
        Context context = Utils.getContext();
        if (context == null || videoId == null || videoId.isEmpty() || uri == null) {
            return null;
        }

        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            String ttmlContent = readStream(is);

            // Validar y parsear usando el TTMLParser nativo de Morphe
            Lyrics parsed = TTMLParser.ttmlToLyrics(ttmlContent, PROVIDER_NAME, null);
            if (parsed == null || parsed.isEmpty()) {
                return null;
            }

            // Guardar copia interna persistente asociada al videoId
            File dir = LyricsDirectories.directory(context, DIR_IMPORTED);
            if (dir != null) {
                File outFile = new File(dir, videoId + ".ttml");
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(ttmlContent.getBytes(StandardCharsets.UTF_8));
                }
            }

            return parsed;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to import TTML file", ex);
            return null;
        }
    }

    @Nullable
    public static Lyrics loadImported(String videoId) {
        if (videoId == null || videoId.isEmpty()) return null;
        try {
            File dir = LyricsDirectories.directory(DIR_IMPORTED);
            if (dir == null) return null;

            File file = new File(dir, videoId + ".ttml");
            if (!file.exists() || !file.isFile()) return null;

            try (FileInputStream fis = new FileInputStream(file)) {
                String content = readStream(fis);
                return TTMLParser.ttmlToLyrics(content, PROVIDER_NAME, null);
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to load imported TTML", ex);
            return null;
        }
    }

    public static boolean deleteImported(String videoId) {
        if (videoId == null || videoId.isEmpty()) return false;
        File dir = LyricsDirectories.directory(DIR_IMPORTED);
        if (dir == null) return false;
        File file = new File(dir, videoId + ".ttml");
        return file.exists() && file.delete();
    }

    private static String readStream(InputStream is) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
