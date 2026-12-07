/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6054
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.Nullable;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomFontFilePreference;
import app.morphe.extension.youtube.settings.Settings;

/** Local font library shared by the caption appearance profiles, independent of the app font. */
public final class CaptionCustomFont {
    private static final String FILE_NAME = "custom_caption_font";
    private static final String DIRECTORY = "caption_fonts";
    private static final int MAX_BYTES = 48 * 1024 * 1024;
    public static final int FIRST_IMPORTED_ID = 1024;
    public static final int IMPORT_FAILED = -1;
    private static boolean initialized;
    private static final Map<Integer, Entry> entries = new LinkedHashMap<>();
    private static final Map<Integer, Typeface> cache = new HashMap<>();

    record Entry(File file, String label) {}

    private CaptionCustomFont() {}

    public static boolean isImported(int id) {
        return id == CaptionAppearanceStyle.CUSTOM_FONT || id >= FIRST_IMPORTED_ID;
    }

    private static void initialize(Context context) {
        if (initialized) return;
        // Keep the first prototype's ID and file readable without requiring reimport.
        File legacy = new File(context.getFilesDir(), FILE_NAME);
        if (legacy.isFile()) {
            entries.put(CaptionAppearanceStyle.CUSTOM_FONT,
                    new Entry(legacy, label(Settings.CAPTION_CUSTOM_FONT_FILE.get())));
        }
        entries.putAll(readEntries(new File(context.getFilesDir(), DIRECTORY)));
        initialized = true;
    }

    static Map<Integer, Entry> readEntries(File directory) {
        Map<Integer, Entry> result = new LinkedHashMap<>();
        File[] files = directory.listFiles();
        if (files != null) {
            Arrays.sort(files, Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
            for (File file : files) {
                String name = file.getName();
                int separator = name.indexOf('_');
                if (!file.isFile() || separator < 0) continue;
                try {
                    int id = Integer.parseInt(name.substring(0, separator));
                    if (id >= FIRST_IMPORTED_ID && separator < name.length() - 1) {
                        result.putIfAbsent(id, new Entry(file, name.substring(separator + 1)));
                    }
                } catch (NumberFormatException ignored) {
                    // Temporary imports and unrelated files are not font options.
                }
            }
        }
        return result;
    }

    @Nullable
    public static synchronized Typeface current(int id) {
        if (!isImported(id) || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !Utils.isContextSet()) return null;
        initialize(Utils.getContext());
        Entry entry = entries.get(id);
        if (entry == null) return null;
        if (!cache.containsKey(id)) cache.put(id, load(entry.file()));
        return cache.get(id);
    }

    public static synchronized List<Integer> options() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !Utils.isContextSet()) return List.of();
        initialize(Utils.getContext());
        List<Integer> result = new ArrayList<>();
        entries.keySet().forEach(id -> {
            if (current(id) != null) result.add(id);
        });
        return result;
    }

    public static synchronized String displayName(int id) {
        if (!Utils.isContextSet()) return "";
        initialize(Utils.getContext());
        Entry entry = entries.get(id);
        return entry == null ? "" : entry.label();
    }

    static String label(String name) {
        // File-provider names are untrusted. Keep a bounded, single-line filename-derived label.
        String clean = name.replaceFirst("(?i)\\.(ttf|otf)$", "").replaceAll("[\\p{Cntrl}\\p{Cf}/\\\\]", " ").trim();
        if (clean.isEmpty()) clean = "Font";
        int length = clean.codePointCount(0, clean.length());
        return length <= 55 ? clean : clean.substring(0, clean.offsetByCodePoints(0, 55));
    }

    public static synchronized boolean remove(int id) {
        if (!Utils.isContextSet()) return false;
        initialize(Utils.getContext());
        Entry entry = entries.get(id);
        if (entry == null) return false;
        if (entry.file().exists() && !entry.file().delete()) return false;
        entries.remove(id);
        cache.remove(id);
        if (id == CaptionAppearanceStyle.CUSTOM_FONT) Settings.CAPTION_CUSTOM_FONT_FILE.resetToDefault();
        return true;
    }

    @Nullable
    private static Typeface load(File file) {
        if (!file.isFile() || file.length() < 12 || file.length() > MAX_BYTES) return null;
        try {
            Font font = new Font.Builder(file).build();
            return new Typeface.CustomFallbackBuilder(new FontFamily.Builder(font).build())
                    .setSystemFallback("sans-serif").setStyle(font.getStyle()).build();
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not load caption font", ex);
            return null;
        }
    }

    // Shared by validation and import tests. Never trust a provider's MIME type or reported size.
    static void copyFont(InputStream input, OutputStream output, int limit) throws IOException {
        byte[] header = new byte[4];
        new DataInputStream(input).readFully(header);
        int magic = java.nio.ByteBuffer.wrap(header).getInt();
        if (magic != 0x00010000 && magic != 0x4F54544F && magic != 0x74727565 || limit < 12) {
            throw new IOException("Not a TTF or OTF font");
        }
        output.write(header);
        int count = header.length;
        byte[] buffer = new byte[8192];
        for (int n; (n = input.read(buffer)) != -1;) {
            if (n > limit - count) throw new IOException("Caption font too large");
            output.write(buffer, 0, n);
            count += n;
        }
        if (count < 12) throw new IOException("Truncated caption font");
    }

    /** Called off the main thread. A failed import leaves the previously selected font intact. */
    public static int importFile(Context context, Uri uri) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return IMPORT_FAILED;
        File temp = null;
        try {
            String name = CustomFontFilePreference.getFileName(context, uri);
            if (name == null) return IMPORT_FAILED;
            String lower = name.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".ttf") && !lower.endsWith(".otf")) return IMPORT_FAILED;
            File directory = new File(context.getFilesDir(), DIRECTORY);
            if (!directory.isDirectory() && !directory.mkdirs()) return IMPORT_FAILED;
            temp = File.createTempFile("caption_font_", ".tmp", directory);
            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 OutputStream output = new FileOutputStream(temp)) {
                if (input == null) return IMPORT_FAILED;
                copyFont(input, output, MAX_BYTES);
            }
            Typeface imported = load(temp);
            if (imported == null) return IMPORT_FAILED;
            synchronized (CaptionCustomFont.class) {
                initialize(context);
                int id;
                // Stable local IDs do not shift on deletion or accidentally select a new font.
                do {
                    id = UUID.randomUUID().hashCode() & Integer.MAX_VALUE;
                } while (id < FIRST_IMPORTED_ID || entries.containsKey(id));
                String label = label(name);
                File target = new File(directory, id + "_" + label);
                if (!temp.renameTo(target)) return IMPORT_FAILED;
                entries.put(id, new Entry(target, label));
                cache.put(id, imported);
                return id;
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not import caption font", ex);
            return IMPORT_FAILED;
        } finally {
            if (temp != null) Utils.deleteQuietly(temp);
        }
    }
}
