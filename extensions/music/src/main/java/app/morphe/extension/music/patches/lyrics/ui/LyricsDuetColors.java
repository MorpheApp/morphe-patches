/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Resolves multi-agent / duet lyric colors. Slots are generated from the actual agents in the
 * current lyrics instead of a fixed singer count. Unset slots inherit the normal lyric color.
 */
public final class LyricsDuetColors {

    /** One selectable color slot for a detected agent in the lyrics. */
    public record DuetSlot(String key, String agentId) {
        public DuetSlot {
            key = key == null ? "" : key.trim();
            agentId = agentId == null ? key : agentId.trim();
        }
    }

    public static final String AGENT_V1 = "v1";
    public static final String AGENT_V2 = "v2";
    public static final String AGENT_V3 = "v3";
    public static final String AGENT_V4 = "v4";
    public static final String AGENT_V1000 = "v1000";
    public static final String AGENT_V2000 = "v2000";

    public static final List<String> DUET_AGENT_IDS = List.of(
            AGENT_V1, AGENT_V2, AGENT_V3, AGENT_V4, AGENT_V1000, AGENT_V2000);
    public static final List<String> COLOR_AGENT_IDS = List.of(
            AGENT_V2, AGENT_V3, AGENT_V4, AGENT_V1000, AGENT_V2000);
    /**
     * Colorful text color presets, given in order as the default colors of the agents.
     * The grey and black presets are left out, as they are hard to tell from the normal lines.
     */
    private static final int[] AGENT_PRESET_SLOTS = {3, 4, 5, 6, 7};
    private static final Pattern NUMBERED_AGENT = Pattern.compile("v(\\d{1,4})");
    /** Order of the agents that are not numbered, which use the same preset as v1000. */
    private static final int UNNUMBERED_AGENT_ORDER = 3;

    private static final int[] EMPTY_INT_ARRAY = new int[0];
    private static final List<DuetSlot> EMPTY_SLOTS = List.of();
    private static final String AGENT_COLOR_PREFIX = "morphe_music_lyrics_duet_agent_color_";

    /**
     * Precomputed per-track resolution state so long lyric builds avoid O(N^2) line scans and
     * repeated SharedPreferences lookups.
     */
    public static final class DuetPlan {
        private static final DuetPlan INACTIVE = new DuetPlan(
                false, EMPTY_SLOTS, EMPTY_INT_ARRAY, EMPTY_INT_ARRAY);

        private final boolean duetTrack;
        private final List<DuetSlot> slots;
        private final int[] lineSlotByLine;
        private final int[] lineColors;

        private DuetPlan(
                boolean duetTrack,
                List<DuetSlot> slots,
                int[] lineSlotByLine,
                int[] lineColors) {
            this.duetTrack = duetTrack;
            this.slots = slots;
            this.lineSlotByLine = lineSlotByLine;
            this.lineColors = lineColors;
        }

        /** {@return dynamic per-agent slots, in first-seen lyric order.} */
        public List<DuetSlot> slots() {
            return slots;
        }

        @Nullable
        public DuetSlot slotForLine(int lineIndex) {
            if (!duetTrack || lineIndex < 0 || lineIndex >= lineSlotByLine.length) {
                return null;
            }
            int slotIndex = lineSlotByLine[lineIndex];
            if (slotIndex < 0 || slotIndex >= slots.size()) {
                return null;
            }
            return slots.get(slotIndex);
        }

        /** {@return explicit per-track color, or 0 when this line uses normal lyric color.} */
        public int colorForLine(int lineIndex) {
            if (!duetTrack || lineIndex < 0 || lineIndex >= lineColors.length) {
                return 0;
            }
            return lineColors[lineIndex];
        }
    }

    private record Scan(
            boolean duetTrack,
            List<DuetSlot> slots,
            int[] lineSlotByLine) {
    }

    private LyricsDuetColors() {
    }

    /** Builds an active duet plan, or inactive in O(1) when this is not a multi-agent song. */
    public static DuetPlan activePlanFor(@Nullable Lyrics lyrics) {
        if (!isEnabled() || !isDuetSong(lyrics)) {
            return DuetPlan.INACTIVE;
        }
        return planFor(lyrics, globalSavedColors(lyrics));
    }

    public static boolean isEnabled() {
        return Settings.LYRICS_DUET_COLORS_ENABLED.get();
    }

    /** Builds a scanned plan with no saved colors. */
    public static DuetPlan planFor(@Nullable Lyrics lyrics) {
        return planFor(lyrics, Map.of());
    }

    /** Builds a plan for {@code lyrics}; {@code savedColors} is keyed by {@link DuetSlot#key()}. */
    public static DuetPlan planFor(@Nullable Lyrics lyrics, @Nullable Map<String, Integer> savedColors) {
        Scan scan = scan(lyrics);
        if (!scan.duetTrack()) {
            return DuetPlan.INACTIVE;
        }

        List<DuetSlot> slots = scan.slots();
        int slotCount = slots.size();
        int[] slotColors = new int[slotCount];
        Map<String, Integer> colors = savedColors == null ? Map.of() : savedColors;
        for (int i = 0; i < slotCount; i++) {
            String key = slots.get(i).key();
            if (AGENT_V1.equalsIgnoreCase(key.trim())) {
                slotColors[i] = 0;
            } else {
                Integer color = findSavedColor(colors, key);
                slotColors[i] = color == null ? 0 : (color | 0xFF000000);
            }
        }

        int count = scan.lineSlotByLine().length;
        int[] lineColors = new int[count];
        for (int i = 0; i < count; i++) {
            int slotIndex = scan.lineSlotByLine()[i];
            if (slotIndex >= 0 && slotIndex < slotCount) {
                lineColors[i] = slotColors[slotIndex];
            }
        }
        return new DuetPlan(true, List.copyOf(slots), scan.lineSlotByLine(), lineColors);
    }

    /** {@return dynamic color slots for current lyrics; empty when not a duet song.} */
    public static List<DuetSlot> slotsFor(@Nullable Lyrics lyrics) {
        return scan(lyrics).slots();
    }

    @Nullable
    public static String firstEditableAgent(@Nullable Lyrics lyrics) {
        for (DuetSlot slot : slotsFor(lyrics)) {
            if (!AGENT_V1.equalsIgnoreCase(slot.key())) {
                return slot.key();
            }
        }
        return null;
    }

    /** Hash used by rendering caches; changes when saved global colors change. */
    public static int paletteSignature(@Nullable Lyrics lyrics) {
        return Objects.hash(isEnabled(), globalSavedColors(lyrics));
    }

    /** Public accessor for package-private lyric color helpers used by settings UI. */
    public static int normalLineTextColor() {
        return LyricsColors.lineTextColor() | 0xFF000000;
    }

    public static boolean isSettingKey(@Nullable String key) {
        if (key == null) {
            return false;
        }
        if (Settings.LYRICS_DUET_COLORS_ENABLED.key.equals(key)) {
            return true;
        }
        for (String agentId : COLOR_AGENT_IDS) {
            StringSetting setting = settingFor(agentId);
            if (setting != null && setting.key.equals(key)) {
                return true;
            }
        }
        return false;
    }

    public static String defaultHex(String agentId) {
        String canonical = canonicalAgentId(agentId);
        if (AGENT_V1.equals(canonical)) {
            return formatRgbHex(normalLineTextColor());
        }
        int slot = AGENT_PRESET_SLOTS[agentOrder(canonical) % AGENT_PRESET_SLOTS.length];
        return formatRgbHex(LyricsShareCardRenderer.textColorPreset(slot));
    }

    private static int agentOrder(String canonical) {
        int knownIndex = COLOR_AGENT_IDS.indexOf(canonical);
        if (knownIndex >= 0) {
            return knownIndex;
        }
        // Other numbered agents continue after v2, v3 and v4.
        Matcher matcher = NUMBERED_AGENT.matcher(canonical);
        return matcher.matches()
                ? Math.max(0, Integer.parseInt(matcher.group(1)) - 2)
                : UNNUMBERED_AGENT_ORDER;
    }

    public static int defaultColor(String agentId) {
        return parseHexOrDefault(defaultHex(agentId), 0xFFFFFFFF);
    }

    public static String savedHex(String agentId) {
        return formatRgbHex(savedColor(agentId));
    }

    public static int savedColor(String agentId) {
        String canonical = canonicalAgentId(agentId);
        if (AGENT_V1.equals(canonical)) {
            return normalLineTextColor();
        }
        StringSetting setting = settingFor(canonical);
        if (setting != null) {
            return parseHexOrDefault(setting.get(), defaultColor(canonical));
        }
        String saved = Setting.preferences.preferences.getString(AGENT_COLOR_PREFIX + canonical, null);
        return parseHexOrDefault(saved, defaultColor(canonical));
    }

    public static void saveHex(String agentId, @Nullable String hex) {
        String canonical = canonicalAgentId(agentId);
        if (AGENT_V1.equals(canonical)) {
            return;
        }
        String value = formatRgbHex(parseHexOrDefault(hex, defaultColor(canonical)));
        StringSetting setting = settingFor(canonical);
        if (setting != null) {
            setting.save(value);
            return;
        }
        Setting.preferences.preferences.edit().putString(AGENT_COLOR_PREFIX + canonical, value).apply();
    }

    public static void resetAllToDefaults() {
        Settings.LYRICS_DUET_COLORS_ENABLED.resetToDefault();
        for (String agentId : COLOR_AGENT_IDS) {
            StringSetting setting = settingFor(agentId);
            if (setting != null) {
                setting.resetToDefault();
            }
        }
        SharedPreferences prefs = Setting.preferences.preferences;
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : new ArrayList<>(prefs.getAll().keySet())) {
            if (key.startsWith(AGENT_COLOR_PREFIX)) {
                editor.remove(key);
            }
        }
        editor.apply();
    }

    public static Map<String, Integer> globalSavedColors() {
        Map<String, Integer> colors = new HashMap<>();
        for (String agentId : COLOR_AGENT_IDS) {
            colors.put(agentId, savedColor(agentId) | 0xFF000000);
        }
        return colors;
    }

    public static Map<String, Integer> globalSavedColors(@Nullable Lyrics lyrics) {
        Map<String, Integer> colors = globalSavedColors();
        for (DuetSlot slot : slotsFor(lyrics)) {
            String key = slot.key();
            if (!AGENT_V1.equalsIgnoreCase(key.trim())) {
                colors.put(key, savedColor(key) | 0xFF000000);
            }
        }
        return colors;
    }

    @Nullable
    private static StringSetting settingFor(@Nullable String agentId) {
        String canonical = canonicalAgentId(agentId);
        return switch (canonical) {
            case AGENT_V2 -> Settings.LYRICS_DUET_COLOR_V2;
            case AGENT_V3 -> Settings.LYRICS_DUET_COLOR_V3;
            case AGENT_V4 -> Settings.LYRICS_DUET_COLOR_V4;
            case AGENT_V1000 -> Settings.LYRICS_DUET_COLOR_V1000;
            case AGENT_V2000 -> Settings.LYRICS_DUET_COLOR_V2000;
            default -> null;
        };
    }

    private static String canonicalAgentId(@Nullable String agentId) {
        if (agentId == null) {
            return "";
        }
        String trimmed = agentId.trim();
        for (String known : DUET_AGENT_IDS) {
            if (known.equalsIgnoreCase(trimmed)) {
                return known;
            }
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    @Nullable
    private static Integer findSavedColor(Map<String, Integer> colors, String key) {
        Integer exact = colors.get(key);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, Integer> entry : colors.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    public static String formatRgbHex(int argb) {
        return String.format(Locale.US, "#%06X", argb & 0x00FFFFFF);
    }

    public static int parseHexOrDefault(@Nullable String hex, int fallback) {
        if (hex == null) {
            return fallback | 0xFF000000;
        }
        String trimmed = hex.trim();
        if (trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1);
        }
        if ((trimmed.length() == 6 || trimmed.length() == 8) && isAsciiHex(trimmed)) {
            return ((int) Long.parseLong(trimmed, 16)) | 0xFF000000;
        }
        return fallback | 0xFF000000;
    }

    /**
     * Returns true when {@code lyrics} represents a genuine multi-agent / duet song rather than
     * a solo track where every line happens to carry one agent id.
     */
    public static boolean isDuetSong(@Nullable Lyrics lyrics) {
        if (lyrics == null || lyrics.lines().isEmpty()) {
            return false;
        }
        Set<String> nonCenteredAgents = new HashSet<>();
        boolean hasCenteredAgent = false;
        boolean hasDuetFlag = false;
        for (LyricsLine line : lyrics.lines()) {
            if (line.isDuet()) {
                hasDuetFlag = true;
            }
            String agentId = normalizeAgentId(line.agentId());
            if (agentId == null) {
                continue;
            }
            if (LyricsLine.isCenteredAgentId(agentId)) {
                hasCenteredAgent = true;
            } else {
                nonCenteredAgents.add(canonicalAgentId(agentId));
            }
        }
        return !nonCenteredAgents.isEmpty()
                && (nonCenteredAgents.size() >= 2 || hasCenteredAgent || hasDuetFlag);
    }

    public static int toUnsungColor(int baseArgb) {
        int alpha = Math.round(LyricsColors.UNSUNG_ALPHA * 255f);
        return (alpha << 24) | (baseArgb & 0x00FFFFFF);
    }

    public static int toSecondaryColor(int baseArgb) {
        return (0x66 << 24) | (baseArgb & 0x00FFFFFF);
    }

    private static Scan scan(@Nullable Lyrics lyrics) {
        if (!isDuetSong(lyrics)) {
            return new Scan(false, EMPTY_SLOTS, EMPTY_INT_ARRAY);
        }
        List<LyricsLine> lines = lyrics.lines();
        int count = lines.size();
        int[] parentLeadByLine = new int[count];
        int[] lineSlotByLine = new int[count];
        Arrays.fill(lineSlotByLine, -1);
        List<DuetSlot> slots = new ArrayList<>();
        Map<String, Integer> slotByKey = new HashMap<>();

        int lastLead = -1;
        for (int i = 0; i < count; i++) {
            LyricsLine line = lines.get(i);
            if (!line.isBG()) {
                lastLead = i;
            }
            parentLeadByLine[i] = line.isBG() ? lastLead : i;
        }
        int nextLead = -1;
        for (int i = count - 1; i >= 0; i--) {
            if (!lines.get(i).isBG()) {
                nextLead = i;
            } else if (parentLeadByLine[i] < 0) {
                parentLeadByLine[i] = nextLead;
            }
        }

        // Reserve slots in first-seen order for every real agent, including BG-only agent tags.
        for (LyricsLine line : lines) {
            String agentId = normalizeAgentId(line.agentId());
            if (agentId != null) {
                ensureSlot(slots, slotByKey, agentId);
            }
        }

        for (int i = 0; i < count; i++) {
            LyricsLine line = lines.get(i);
            String key = normalizeAgentId(line.agentId());

            if (key == null && line.isBG()) {
                int parentIdx = parentLeadByLine[i];
                if (parentIdx >= 0) {
                    key = normalizeAgentId(lines.get(parentIdx).agentId());
                }
            }

            if (key == null) {
                key = inferredUnnamedAgentKey(line, slots);
            }
            lineSlotByLine[i] = ensureSlot(slots, slotByKey, key);
        }

        return new Scan(true, slots, lineSlotByLine);
    }

    private static String inferredUnnamedAgentKey(LyricsLine line, List<DuetSlot> slots) {
        if (slots.isEmpty()) {
            return line.isDuet() ? AGENT_V2 : AGENT_V1;
        }
        int preferred = line.isDuet() ? 1 : 0;
        int index = Math.min(preferred, slots.size() - 1);
        return slots.get(index).key();
    }

    private static String nextVnKey(List<DuetSlot> slots) {
        Set<String> used = new HashSet<>();
        for (DuetSlot slot : slots) {
            used.add(slot.key().toLowerCase(Locale.ROOT));
        }
        int n = 1;
        while (used.contains("v" + n)) {
            n++;
        }
        return "v" + n;
    }

    private static int ensureSlot(List<DuetSlot> slots, Map<String, Integer> slotByKey, @Nullable String key) {
        String normalizedKey = key == null ? "" : key.trim();
        for (String known : DUET_AGENT_IDS) {
            if (known.equalsIgnoreCase(normalizedKey)) {
                normalizedKey = known;
                break;
            }
        }
        if (normalizedKey.isEmpty()) {
            normalizedKey = nextVnKey(slots);
        }
        Integer existing = slotByKey.get(normalizedKey);
        if (existing != null) {
            return existing;
        }
        int index = slots.size();
        slots.add(new DuetSlot(normalizedKey, normalizedKey));
        slotByKey.put(normalizedKey, index);
        return index;
    }

    private static boolean isAsciiHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    @Nullable
    private static String normalizeAgentId(@Nullable String agentId) {
        if (agentId == null) {
            return null;
        }
        String trimmed = agentId.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
