/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.graphics.fonts.FontStyle;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Objects;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.Folders;

/**
 * Manages user-uploaded custom {@code .ttf} / {@code .otf} fonts for the lyrics panel
 * (such as SF Pro Bold, Inter Bold, or Inter ExtraBold).
 *
 * <p>Inspects SFNT binary tables ({@code OS/2}, {@code name}, {@code fvar}) so static bold or
 * extra-bold weights keep their crisp native outlines without synthetic double-bolding, and chains
 * the uploaded font ahead of the system {@code sans-serif} fallback family on Android 10+ so
 * missing CJK, Kana, Hangul, or emoji glyphs still render cleanly.
 */
public final class LyricsFontManager {

    private static final String STORED_FONT_BASENAME = "custom_lyrics_font";
    private static final String TEMP_FONT_NAME = "custom_lyrics_font.tmp";
    private static final int MAX_FONT_BYTES = 48 * 1024 * 1024; // 48 MB safety cap

    private static final int TAG_OTTO = 0x4F54544F; // 'OTTO'
    private static final int TAG_TRUE = 0x74727565; // 'true'
    private static final int TAG_TTCF = 0x74746366; // 'ttcf'
    private static final int TAG_OS2 = 0x4F532F32;  // 'OS/2'
    private static final int TAG_NAME = 0x6E616D65; // 'name'
    private static final int TAG_FVAR = 0x66766172; // 'fvar'
    private static final int TAG_WGHT = 0x77676874; // 'wght'
    private static final int TAG_WDTH = 0x77647468; // 'wdth'

    private static volatile boolean initialized;
    private static volatile int fontRevision;

    /** Cached typefaces and the setting they were loaded for, one per display surface. */
    private static final class Slot {
        @Nullable volatile Typeface main;
        @Nullable volatile Typeface regular;
        @Nullable volatile FontMetadata metadata;
        @Nullable String loadedSetting;
    }

    private static final Slot PANEL_SLOT = new Slot();
    private static final Slot FULLSCREEN_SLOT = new Slot();

    private LyricsFontManager() {
    }

    /** Parsed SFNT binary properties for an uploaded font file. */
    public record FontMetadata(
            boolean valid,
            String displayName,
            int weight,
            boolean italic,
            boolean hasWeightAxis,
            boolean hasWidthAxis
    ) {
        static final FontMetadata INVALID = new FontMetadata(false, "", 400, false, false, false);
    }

    /** Result of importing a user-picked font URI. */
    public record FontImportResult(boolean success, String displayLabel) {
    }

    /**
     * Validates an SFNT ({@code .ttf}, {@code .otf}, {@code .ttc}) byte array and extracts its
     * display name, native weight class, and variable-font axis support.
     */
    public static FontMetadata parseFontMetadata(@Nullable byte[] data) {
        if (data == null || data.length < 12) {
            return FontMetadata.INVALID;
        }
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);
        int sfntOffset = 0;
        int magic = buf.getInt(0);
        if (magic == TAG_TTCF) {
            if (data.length < 16) {
                return FontMetadata.INVALID;
            }
            int numFonts = buf.getInt(8);
            if (numFonts <= 0) {
                return FontMetadata.INVALID;
            }
            long firstOffset = buf.getInt(12) & 0xFFFFFFFFL;
            if (firstOffset < 12 || firstOffset + 12 > data.length) {
                return FontMetadata.INVALID;
            }
            sfntOffset = (int) firstOffset;
            magic = buf.getInt(sfntOffset);
        }
        if (magic != 0x00010000 && magic != TAG_OTTO && magic != TAG_TRUE) {
            return FontMetadata.INVALID;
        }

        int numTables = buf.getShort(sfntOffset + 4) & 0xFFFF;
        long dirEnd = (long) sfntOffset + 12L + (long) numTables * 16L;
        if (numTables == 0 || numTables > 256 || dirEnd > data.length) {
            return FontMetadata.INVALID;
        }

        int os2Offset = -1, os2Len = 0;
        int nameOffset = -1, nameLen = 0;
        int fvarOffset = -1, fvarLen = 0;

        for (int i = 0; i < numTables; i++) {
            int rec = sfntOffset + 12 + i * 16;
            int tag = buf.getInt(rec);
            long tOff = buf.getInt(rec + 8) & 0xFFFFFFFFL;
            long tLen = buf.getInt(rec + 12) & 0xFFFFFFFFL;
            if (tOff + tLen > data.length) {
                continue;
            }
            if (tag == TAG_OS2) {
                os2Offset = (int) tOff;
                os2Len = (int) tLen;
            } else if (tag == TAG_NAME) {
                nameOffset = (int) tOff;
                nameLen = (int) tLen;
            } else if (tag == TAG_FVAR) {
                fvarOffset = (int) tOff;
                fvarLen = (int) tLen;
            }
        }

        int weight = 700;
        boolean italic = false;
        if (os2Offset >= 0 && os2Len >= 64) {
            int w = buf.getShort(os2Offset + 4) & 0xFFFF;
            if (w >= 100 && w <= 1000) {
                weight = w;
            }
            int fsSelection = buf.getShort(os2Offset + 62) & 0xFFFF;
            italic = (fsSelection & 0x01) != 0;
        }

        boolean hasWeightAxis = false;
        boolean hasWidthAxis = false;
        if (fvarOffset >= 0 && fvarLen >= 16) {
            int axesArrayOffset = buf.getShort(fvarOffset + 4) & 0xFFFF;
            int axisCount = buf.getShort(fvarOffset + 8) & 0xFFFF;
            int axisSize = buf.getShort(fvarOffset + 10) & 0xFFFF;
            if (axisSize >= 20 && axisCount > 0 && axisCount <= 32) {
                for (int a = 0; a < axisCount; a++) {
                    long axPos = (long) fvarOffset + axesArrayOffset + (long) a * axisSize;
                    if (axPos + 4 > fvarOffset + fvarLen || axPos + 4 > data.length) {
                        break;
                    }
                    int axTag = buf.getInt((int) axPos);
                    if (axTag == TAG_WGHT) {
                        hasWeightAxis = true;
                    } else if (axTag == TAG_WDTH) {
                        hasWidthAxis = true;
                    }
                }
            }
        }

        String displayName = "";
        if (nameOffset >= 0 && nameLen >= 6) {
            displayName = extractDisplayName(buf, data, nameOffset, nameLen);
        }

        return new FontMetadata(true, displayName, weight, italic, hasWeightAxis, hasWidthAxis);
    }

    private record NameEntry(int nameId, String text, boolean preferredEnglish) {
    }

    private static String extractDisplayName(ByteBuffer buf, byte[] data, int nameOffset, int nameLen) {
        int count = buf.getShort(nameOffset + 2) & 0xFFFF;
        int stringStorageOffset = buf.getShort(nameOffset + 4) & 0xFFFF;
        if (count == 0 || count > 2048) {
            return "";
        }
        long tableEnd = Math.min((long) nameOffset + nameLen, data.length);
        int stringBase = nameOffset + stringStorageOffset;

        String fullName = null;
        String family = null;
        String subfamily = null;
        String typographicFamily = null;
        String typographicSubfamily = null;

        for (int i = 0; i < count; i++) {
            long rec = (long) nameOffset + 6L + (long) i * 12L;
            if (rec + 12 > tableEnd) {
                break;
            }
            NameEntry entry = decodeNameEntry(buf, data, (int) rec, stringBase, tableEnd);
            if (entry == null) {
                continue;
            }
            switch (entry.nameId()) {
                case 4 -> {
                    if (fullName == null || entry.preferredEnglish()) fullName = entry.text();
                }
                case 1 -> {
                    if (family == null || entry.preferredEnglish()) family = entry.text();
                }
                case 2 -> {
                    if (subfamily == null || entry.preferredEnglish()) subfamily = entry.text();
                }
                case 16 -> {
                    if (typographicFamily == null || entry.preferredEnglish()) typographicFamily = entry.text();
                }
                case 17 -> {
                    if (typographicSubfamily == null || entry.preferredEnglish()) {
                        typographicSubfamily = entry.text();
                    }
                }
                default -> {
                }
            }
        }

        if (typographicFamily != null) {
            return formatFamilyName(typographicFamily, typographicSubfamily);
        }
        if (fullName != null) {
            return fullName;
        }
        return family != null ? formatFamilyName(family, subfamily) : "";
    }

    @Nullable
    private static NameEntry decodeNameEntry(ByteBuffer buf, byte[] data, int rec,
                                             int stringBase, long tableEnd) {
        int platformId = buf.getShort(rec) & 0xFFFF;
        int encodingId = buf.getShort(rec + 2) & 0xFFFF;
        int languageId = buf.getShort(rec + 4) & 0xFFFF;
        int nameId = buf.getShort(rec + 6) & 0xFFFF;
        int strLen = buf.getShort(rec + 8) & 0xFFFF;
        int strOff = buf.getShort(rec + 10) & 0xFFFF;

        if (nameId != 1 && nameId != 2 && nameId != 4 && nameId != 16 && nameId != 17) {
            return null;
        }
        long absStr = (long) stringBase + strOff;
        if (strLen == 0 || absStr < 0 || absStr + strLen > tableEnd) {
            return null;
        }

        String decoded = null;
        boolean preferredEnglish = false;
        if (platformId == 3 && (encodingId == 1 || encodingId == 10)) {
            decoded = new String(data, (int) absStr, strLen, StandardCharsets.UTF_16BE).trim();
            preferredEnglish = (languageId == 0x0409);
        } else if (platformId == 0) {
            decoded = new String(data, (int) absStr, strLen, StandardCharsets.UTF_16BE).trim();
            preferredEnglish = (languageId == 0);
        } else if (platformId == 1 && encodingId == 0) {
            decoded = new String(data, (int) absStr, strLen, StandardCharsets.ISO_8859_1).trim();
            preferredEnglish = (languageId == 0);
        }
        return decoded == null || decoded.isEmpty() ? null : new NameEntry(nameId, decoded, preferredEnglish);
    }

    private static String formatFamilyName(String family, @Nullable String subfamily) {
        if (subfamily != null && !subfamily.isEmpty()
                && !family.toLowerCase(Locale.ROOT).contains(subfamily.toLowerCase(Locale.ROOT))) {
            return family + " " + subfamily;
        }
        return family;
    }

    static FontMetadata parseFontMetadata(File file) {
        if (!file.isFile()) {
            return FontMetadata.INVALID;
        }
        long len = file.length();
        if (len < 12 || len > MAX_FONT_BYTES) {
            return FontMetadata.INVALID;
        }
        try {
            byte[] bytes = new byte[(int) len];
            try (InputStream in = new FileInputStream(file)) {
                int offset = 0;
                while (offset < bytes.length) {
                    int r = in.read(bytes, offset, bytes.length - offset);
                    if (r < 0) break;
                    offset += r;
                }
                if (offset < 12) {
                    return FontMetadata.INVALID;
                }
                return parseFontMetadata(bytes);
            }
        } catch (Throwable ex) {
            Logger.printExceptionIfDebug(() -> "Could not read font: " + file, ex);
            return FontMetadata.INVALID;
        }
    }

    private static Slot slotOf(boolean fullscreenSlot) {
        return fullscreenSlot ? FULLSCREEN_SLOT : PANEL_SLOT;
    }

    private static StringSetting settingOf(boolean fullscreenSlot) {
        return fullscreenSlot ? Settings.LYRICS_FULLSCREEN_CUSTOM_FONT : Settings.LYRICS_CUSTOM_FONT;
    }

    /** The slot a surface actually reads: fullscreen has its own only when separated and set. */
    private static Slot slotForSurface(boolean fullscreen) {
        return fullscreen && Settings.LYRICS_TEXT_COLOR_SEPARATE.get()
                && !Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.get().trim().isEmpty()
                ? FULLSCREEN_SLOT : PANEL_SLOT;
    }

    private static String effectiveSettingValue(boolean fullscreen) {
        return slotForSurface(fullscreen) == FULLSCREEN_SLOT
                ? Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.get()
                : Settings.LYRICS_CUSTOM_FONT.get();
    }

    /** Returns the primary bold/display typeface used for lyric lines, romaji, ruby, and share cards. */
    public static Typeface mainTypeface() {
        return mainTypeface(false);
    }

    public static Typeface mainTypeface(boolean fullscreen) {
        ensureLoaded();
        Typeface custom = slotForSurface(fullscreen).main;
        return custom != null ? custom : Typeface.DEFAULT_BOLD;
    }

    /** Returns the regular/footer typeface, or the custom typeface when active. */
    public static Typeface regularOrMainTypeface() {
        return regularOrMainTypeface(false);
    }

    public static Typeface regularOrMainTypeface(boolean fullscreen) {
        ensureLoaded();
        Typeface custom = slotForSurface(fullscreen).regular;
        return custom != null ? custom : Typeface.create("sans-serif", Typeface.NORMAL);
    }

    /**
     * Optional OpenType variation settings for the active font, or {@code null} when static or
     * using the platform default.
     */
    @Nullable
    public static String mainFontVariation() {
        return mainFontVariation(false);
    }

    @Nullable
    public static String mainFontVariation(boolean fullscreen) {
        ensureLoaded();
        Slot slot = slotForSurface(fullscreen);
        FontMetadata meta = slot.metadata;
        if (slot.main != null && meta != null && meta.hasWeightAxis()) {
            int targetWeight = Math.max(700, meta.weight());
            return "'wght' " + targetWeight;
        }
        return null;
    }

    /** {@return human-readable label for the active custom font, or empty string if default} */
    public static String activeFontSummaryName() {
        return activeFontSummaryName(false);
    }

    public static String activeFontSummaryName(boolean fullscreen) {
        String raw = effectiveSettingValue(fullscreen);
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        int sep = raw.indexOf('|');
        return sep >= 0 ? raw.substring(sep + 1).trim() : raw.trim();
    }

    @Nullable
    private static String storedFileNameFromSetting(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        int sep = raw.indexOf('|');
        String filePart = sep >= 0 ? raw.substring(0, sep).trim() : raw.trim();
        return filePart.isEmpty() ? null : filePart;
    }

    private static void ensureLoaded() {
        if (initialized) {
            return;
        }
        Context ctx = Utils.getContext();
        if (ctx != null) {
            if (Utils.isCurrentlyOnMainThread()) {
                initialized = true;
                Context appContext = ctx.getApplicationContext();
                Utils.runOnBackgroundThread(() -> {
                    reload(appContext, false);
                    reload(appContext, true);
                    if (PANEL_SLOT.main != null || FULLSCREEN_SLOT.main != null) {
                        Utils.runOnMainThread(LyricsPanelInstaller::onCustomFontLoaded);
                    }
                });
            } else {
                reload(ctx, false);
                reload(ctx, true);
            }
        }
    }

    /**
     * Monotonically incremented whenever the active lyrics font configuration reloads so cached
     * layouts and word-sweep animators invalidate cleanly.
     */
    public static int revision() {
        return fontRevision;
    }

    /**
     * Reloads the font after the setting changed. Importing and clearing a font already does.
     *
     * @return If the font was reloaded.
     */
    static synchronized boolean reloadIfChanged(Context context) {
        return reloadIfChanged(context, false);
    }

    static synchronized boolean reloadIfChanged(Context context, boolean fullscreenSlot) {
        Slot slot = slotOf(fullscreenSlot);
        if (Objects.equals(settingOf(fullscreenSlot).get(), slot.loadedSetting)) {
            return false;
        }
        reload(context, fullscreenSlot);
        return true;
    }

    public static synchronized void reload(@Nullable Context context) {
        reload(context, false);
    }

    public static synchronized void reload(@Nullable Context context, boolean fullscreenSlot) {
        Slot slot = slotOf(fullscreenSlot);
        initialized = true;
        fontRevision++;
        slot.main = null;
        slot.regular = null;
        slot.metadata = null;
        slot.loadedSetting = null; // Set below, once the caches match the setting.

        if (context == null) {
            return;
        }
        String setting = settingOf(fullscreenSlot).get();
        String storedFileName = storedFileNameFromSetting(setting);
        if (storedFileName == null) {
            slot.loadedSetting = setting;
            return;
        }
        File dir = LyricsDirectories.directory(context, LyricsDirectories.FONT);
        if (dir == null) {
            return;
        }
        File fontFile = new File(dir, storedFileName);
        if (!fontFile.isFile()) {
            Logger.printInfo(() -> "Custom lyrics font file missing, resetting setting: " + fontFile);
            settingOf(fullscreenSlot).resetToDefault();
            slot.loadedSetting = settingOf(fullscreenSlot).get();
            return;
        }

        FontMetadata meta = parseFontMetadata(fontFile);
        if (!meta.valid()) {
            Logger.printInfo(() -> "Custom lyrics font invalid SFNT header, resetting: " + fontFile);
            settingOf(fullscreenSlot).resetToDefault();
            slot.loadedSetting = settingOf(fullscreenSlot).get();
            return;
        }

        Typeface mainTf = buildAndroidTypeface(fontFile, meta, true);
        if (mainTf == null) {
            Logger.printInfo(() -> "Android Typeface could not load custom lyrics font: " + fontFile);
            settingOf(fullscreenSlot).resetToDefault();
            slot.loadedSetting = settingOf(fullscreenSlot).get();
            return;
        }
        Typeface regTf = buildAndroidTypeface(fontFile, meta, false);
        slot.metadata = meta;
        slot.main = mainTf;
        slot.regular = regTf != null ? regTf : mainTf;
        slot.loadedSetting = setting;
    }

    @Nullable
    private static Typeface buildAndroidTypeface(File fontFile, FontMetadata meta, boolean boldRole) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return buildApi29Typeface(fontFile, meta, boldRole);
            }
            return new Typeface.Builder(fontFile).build();
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not construct custom lyrics Typeface from " + fontFile, ex);
            try {
                return Typeface.createFromFile(fontFile);
            } catch (Throwable fallbackEx) {
                Logger.printDebug(() -> "Fallback Typeface from file failed: " + fallbackEx);
                return null;
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static Typeface buildApi29Typeface(File fontFile, FontMetadata meta, boolean boldRole)
            throws IOException {
        int rawWeight = meta.hasWeightAxis()
                ? (boldRole ? Math.max(700, meta.weight()) : 500)
                : meta.weight();
        int targetWeight = Math.max(100, Math.min(1000, rawWeight));
        int slant = meta.italic() ? FontStyle.FONT_SLANT_ITALIC : FontStyle.FONT_SLANT_UPRIGHT;
        FontFamily family = buildApi29FontFamily(fontFile, meta, targetWeight, slant);
        return new Typeface.CustomFallbackBuilder(family)
                .setSystemFallback("sans-serif")
                .setStyle(new FontStyle(targetWeight, slant))
                .build();
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static FontFamily buildApi29FontFamily(File fontFile, FontMetadata meta,
                                                   int targetWeight, int slant) throws IOException {
        Font.Builder builder = new Font.Builder(fontFile)
                .setWeight(targetWeight)
                .setSlant(slant);
        if (meta.hasWeightAxis()) {
            builder.setFontVariationSettings("'wght' " + targetWeight);
        }
        return new FontFamily.Builder(builder.build()).build();
    }

    /**
     * Copies a picked {@code .ttf} / {@code .otf} document URI into the lyrics font directory,
     * validates both SFNT headers and Android {@link Typeface} decoding, and activates it.
     */
    public static synchronized FontImportResult importFontFile(
            Context context,
            Uri uri,
            @Nullable String pickedDisplayName) {
        return importFontFile(context, uri, pickedDisplayName, false);
    }

    public static synchronized FontImportResult importFontFile(
            Context context,
            Uri uri,
            @Nullable String pickedDisplayName,
            boolean fullscreenSlot) {
        File dir = LyricsDirectories.directory(context, LyricsDirectories.FONT);
        if (dir == null || (!dir.exists() && !dir.mkdirs())) {
            return new FontImportResult(false, "");
        }
        String safePicked = pickedDisplayName == null ? "" : pickedDisplayName.trim();
        String lower = safePicked.toLowerCase(Locale.ROOT);
        String ext = lower.endsWith(".otf") ? ".otf" : (lower.endsWith(".ttc") ? ".ttc" : ".ttf");
        File tempFile = new File(dir, TEMP_FONT_NAME);

        try {
            long totalBytes = 0L;
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(tempFile)) {
                if (in == null) {
                    return new FontImportResult(false, "");
                }
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    totalBytes += read;
                    if (totalBytes > MAX_FONT_BYTES) {
                        return new FontImportResult(false, "");
                    }
                    out.write(buffer, 0, read);
                }
            }

            FontMetadata meta = parseFontMetadata(tempFile);
            if (!meta.valid()) {
                return new FontImportResult(false, "");
            }
            Typeface testTypeface = buildAndroidTypeface(tempFile, meta, true);
            if (testTypeface == null) {
                return new FontImportResult(false, "");
            }

            String basename = fullscreenSlot ? STORED_FONT_BASENAME + "_fullscreen" : STORED_FONT_BASENAME;
            String targetName = basename + ext;
            File targetFile = new File(dir, targetName);
            Files.move(tempFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            Folders.deleteFiles(dir, name -> isSlotFontFile(name, fullscreenSlot)
                    && !name.equals(targetFile.getName()));

            String label = !meta.displayName().isEmpty()
                    ? meta.displayName()
                    : (!safePicked.isEmpty() ? safePicked : targetName);
            label = label.replace('|', ' ').trim();

            slotOf(fullscreenSlot).loadedSetting = null;
            settingOf(fullscreenSlot).save(targetName + "|" + label);
            reloadIfChanged(context, fullscreenSlot);
            return new FontImportResult(true, label);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to import custom lyrics font", ex);
            return new FontImportResult(false, "");
        } finally {
            Utils.deleteQuietly(tempFile);
        }
    }

    private static boolean isSlotFontFile(String name, boolean fullscreenSlot) {
        String basename = fullscreenSlot ? STORED_FONT_BASENAME + "_fullscreen" : STORED_FONT_BASENAME;
        return name.startsWith(basename + ".");
    }

    /** Deletes the uploaded custom font and restores the default lyrics font. */
    public static synchronized void clearCustomFont(Context context) {
        clearCustomFont(context, false);
    }

    public static synchronized void clearCustomFont(Context context, boolean fullscreenSlot) {
        File dir = LyricsDirectories.directory(context, LyricsDirectories.FONT);
        if (dir != null) {
            Folders.deleteFiles(dir, name -> isSlotFontFile(name, fullscreenSlot));
        }
        slotOf(fullscreenSlot).loadedSetting = null;
        settingOf(fullscreenSlot).resetToDefault();
        reloadIfChanged(context, fullscreenSlot);
    }
}
