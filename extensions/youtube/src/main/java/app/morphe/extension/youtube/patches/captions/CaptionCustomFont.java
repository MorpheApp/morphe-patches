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
import androidx.annotation.RequiresApi;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomFontFilePreference;

/** Local font library shared by the caption appearance profiles, independent of the app font. */
public final class CaptionCustomFont {
    private static final String DIRECTORY = "caption_fonts";
    private static final int MAX_BYTES = 48 * 1024 * 1024;
    private static final int MIN_BYTES = 12;
    private static final int MAX_LABEL_LENGTH = 55;
    private static final int TRUE_TYPE = 0x00010000;
    private static final int OPEN_TYPE = 0x4F54544F; // "OTTO"
    private static final int APPLE_TRUE_TYPE = 0x74727565; // "true"
    public static final int FIRST_IMPORTED_ID = 1024;
    private static final int MAX_IMPORTED_ID = 999_999_999;
    public static final int IMPORT_FAILED = -1;
    // Accept older 10-digit IDs and all filename characters; validate the integer range below.
    private static final Pattern ENTRY_NAME = Pattern.compile("(\\d{4,10})_(.+)", Pattern.DOTALL);
    private static final Random random = new Random();
    @Nullable private static Map<Integer, Entry> entries;
    /** The directory owns metadata. Active spans and visible samples keep their typeface alive. */
    static final class Entry {
        private final File file;
        private final String label;
        @Nullable private WeakReference<Typeface> face;
        private boolean invalid;

        Entry(File file, String label) { this.file = file; this.label = label; }

        String label() { return label; }
        File file() { return file; }

        @RequiresApi(Build.VERSION_CODES.Q)
        @Nullable synchronized Typeface typeface() {
            Typeface cached = face == null ? null : face.get();
            if (cached == null && !invalid) {
                cached = load(file);
                invalid = cached == null;
                if (!invalid) face = new WeakReference<>(cached);
            }
            return cached;
        }
    }

    private CaptionCustomFont() {}

    public static boolean isImported(int id) {
        return id >= FIRST_IMPORTED_ID;
    }

    /** Fonts are loaded from files with APIs added in Android 10. */
    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
    }

    private static Map<Integer, Entry> entries(Context context) {
        if (entries == null) entries = readEntries(new File(context.getFilesDir(), DIRECTORY));
        return entries;
    }

    static Map<Integer, Entry> readEntries(File directory) {
        Map<Integer, Entry> result = new LinkedHashMap<>();
        File[] files = directory.listFiles();
        if (files == null) return result;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
        for (File file : files) {
            // Temporary imports and unrelated files are not font options.
            Matcher matcher = ENTRY_NAME.matcher(file.getName());
            if (!file.isFile() || !matcher.matches()) continue;
            long id = Long.parseLong(Objects.requireNonNull(matcher.group(1)));
            if (id >= FIRST_IMPORTED_ID && id <= Integer.MAX_VALUE)
                result.putIfAbsent((int) id, new Entry(file, matcher.group(2)));
        }
        return result;
    }

    @Nullable
    public static Typeface current(int id) {
        if (!isImported(id) || !isSupported() || !Utils.isContextSet()) return null;
        Entry entry;
        synchronized (CaptionCustomFont.class) { entry = entries(Utils.getContext()).get(id); }
        if (entry == null) return null;
        // Loading one face must not block metadata access or unrelated font loads.
        Typeface face = entry.typeface();
        synchronized (CaptionCustomFont.class) { return entries.get(id) == entry ? face : null; }
    }

    /** Listing names never opens a font. Each face is validated at import and resolved when used. */
    public static synchronized List<Integer> options() {
        if (!isSupported() || !Utils.isContextSet()) return List.of();
        return List.copyOf(entries(Utils.getContext()).keySet());
    }

    public static synchronized String displayName(int id) {
        if (!Utils.isContextSet()) return "";
        Entry entry = entries(Utils.getContext()).get(id);
        return entry == null ? "" : entry.label();
    }

    static String label(String name) {
        // File provider names are untrusted. Keep a bounded, single line label derived from the file name.
        String clean = name.replaceFirst("(?i)\\.(ttf|otf)$", "").replaceAll("[\\p{Cntrl}\\p{Cf}/\\\\]", " ").trim();
        if (clean.isEmpty()) clean = "Font";
        int length = clean.codePointCount(0, clean.length());
        return length <= MAX_LABEL_LENGTH ? clean : clean.substring(0, clean.offsetByCodePoints(0, MAX_LABEL_LENGTH));
    }

    public static synchronized boolean remove(int id) {
        if (!Utils.isContextSet()) return false;
        Map<Integer, Entry> map = entries(Utils.getContext());
        Entry entry = map.get(id);
        if (entry == null) return false;
        if (entry.file().exists() && !entry.file().delete()) {
            Logger.printException(() -> "Could not delete imported caption font");
            return false;
        }
        map.remove(id);
        return true;
    }

    @Nullable
    @RequiresApi(Build.VERSION_CODES.Q)
    private static Typeface load(File file) {
        if (!file.isFile() || file.length() < MIN_BYTES || file.length() > MAX_BYTES) return null;
        try {
            Font font = new Font.Builder(file).build();
            return new Typeface.CustomFallbackBuilder(new FontFamily.Builder(font).build())
                    .setSystemFallback("sans-serif").setStyle(font.getStyle()).build();
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not load imported caption font: " + ex.getClass().getSimpleName());
            return null;
        }
    }

    /** Copies a picked file, checking the header and size. Provider MIME types and sizes are not trusted. */
    static void copyFont(InputStream input, OutputStream output, int limit) throws IOException {
        byte[] header = new byte[4];
        new DataInputStream(input).readFully(header);
        int magic = ByteBuffer.wrap(header).getInt();
        if (magic != TRUE_TYPE && magic != OPEN_TYPE && magic != APPLE_TRUE_TYPE) {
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
        if (count < MIN_BYTES) throw new IOException("Truncated caption font");
    }

    /** Called off the main thread. A failed import leaves the previously selected font intact. */
    public static int importFile(Context context, Uri uri) {
        if (!isSupported()) return IMPORT_FAILED;
        File temp = null;
        try {
            String name = CustomFontFilePreference.getFileName(context, uri);
            if (name == null) return IMPORT_FAILED;
            String lower = name.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".ttf") && !lower.endsWith(".otf")) return IMPORT_FAILED;
            File directory = new File(context.getFilesDir(), DIRECTORY);
            if (!directory.isDirectory() && !directory.mkdirs()) {
                Logger.printException(() -> "Could not create caption font directory");
                return IMPORT_FAILED;
            }
            temp = File.createTempFile("caption_font_", ".tmp", directory);
            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 OutputStream output = new FileOutputStream(temp)) {
                if (input == null) return IMPORT_FAILED;
                copyFont(input, output, MAX_BYTES);
            }
            Typeface imported = load(temp);
            if (imported == null) return IMPORT_FAILED;
            synchronized (CaptionCustomFont.class) {
                Map<Integer, Entry> map = entries(context);
                // Random IDs are not reused after a removal, so a stale profile never selects a different font.
                int id;
                do {
                    id = FIRST_IMPORTED_ID + random.nextInt(MAX_IMPORTED_ID - FIRST_IMPORTED_ID + 1);
                } while (map.containsKey(id));
                String label = label(name);
                File target = new File(directory, id + "_" + label);
                if (!temp.renameTo(target)) {
                    Logger.printException(() -> "Could not save imported caption font");
                    return IMPORT_FAILED;
                }
                Entry entry = new Entry(target, label);
                entry.face = new WeakReference<>(imported);
                map.put(id, entry);
                return id;
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not import caption font: " + ex.getClass().getSimpleName());
            return IMPORT_FAILED;
        } finally {
            if (temp != null) Utils.deleteQuietly(temp);
        }
    }
}
