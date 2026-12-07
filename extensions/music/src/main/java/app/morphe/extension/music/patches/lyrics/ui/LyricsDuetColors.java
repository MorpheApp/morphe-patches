/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Resolves multi-agent / duet lyric colors for TTML vocal roles:
 * Singer 1 (v1), Singer 2 (v2), Singer 3+ (v3, v4, ...), and centered group/chorus (v1000/v2000).
 */
public final class LyricsDuetColors {

    public enum AgentRole {
        VOICE_1,
        VOICE_2,
        VOICE_3,
        GROUP
    }

    public static final String DEFAULT_V1_HEX = "#7AC4FF";
    public static final String DEFAULT_V2_HEX = "#FF8FB8";
    public static final String DEFAULT_V3_HEX = "#FFD479";
    public static final String DEFAULT_GROUP_HEX = "#C69CFF";

    public static final String[] PRESET_HEXES = {
            DEFAULT_V1_HEX,
            DEFAULT_V2_HEX,
            DEFAULT_V3_HEX,
            DEFAULT_GROUP_HEX,
            "#69F0AE",
            "#FF8A80",
            "#FFFFFF",
            "#141416"
    };

    private static final int[] EMPTY_INT_ARRAY = new int[0];

    /**
     * Precomputed per-track resolution state so long lyric builds avoid O(N^2) line scans and
     * repeated SharedPreferences lookups.
     */
    public static final class DuetPlan {
        private static final DuetPlan INACTIVE = new DuetPlan(
                null, false, false, null, EMPTY_INT_ARRAY, EMPTY_INT_ARRAY);

        @Nullable
        private final List<LyricsLine> lines;
        private final boolean duetTrack;
        private final boolean swapped;
        @Nullable
        private final Map<String, Integer> nonNumericSlots;
        private final int[] parentLeadByLine;
        private final int[] roleColors;

        private DuetPlan(
                @Nullable List<LyricsLine> lines,
                boolean duetTrack,
                boolean swapped,
                @Nullable Map<String, Integer> nonNumericSlots,
                int[] parentLeadByLine,
                int[] roleColors) {
            this.lines = lines;
            this.duetTrack = duetTrack;
            this.swapped = swapped;
            this.nonNumericSlots = nonNumericSlots;
            this.parentLeadByLine = parentLeadByLine;
            this.roleColors = roleColors;
        }

        public boolean isDuetTrack() {
            return duetTrack;
        }

        @Nullable
        public AgentRole roleForLine(int lineIndex) {
            if (!duetTrack || lines == null || lineIndex < 0 || lineIndex >= lines.size()) {
                return null;
            }
            LyricsLine line = lines.get(lineIndex);
            String agentId = normalizeAgentId(line.agentId());
            boolean effectiveDuet = line.isDuet();

            if (agentId == null && line.isBG()) {
                int parentIdx = parentLeadByLine[lineIndex];
                if (parentIdx >= 0) {
                    LyricsLine parent = lines.get(parentIdx);
                    agentId = normalizeAgentId(parent.agentId());
                    effectiveDuet = parent.isDuet();
                }
            }

            if (LyricsLine.isCenteredAgentId(agentId)) {
                return AgentRole.GROUP;
            }

            AgentRole role = mapNonCenteredAgentRole(agentId, effectiveDuet, nonNumericSlots);
            if (swapped) {
                if (role == AgentRole.VOICE_1) {
                    return AgentRole.VOICE_2;
                }
                if (role == AgentRole.VOICE_2) {
                    return AgentRole.VOICE_1;
                }
            }
            return role;
        }

        public int colorForLine(int lineIndex) {
            if (roleColors.length == 0) {
                return 0;
            }
            AgentRole role = roleForLine(lineIndex);
            if (role == null) {
                return 0;
            }
            return roleColors[role.ordinal()];
        }
    }

    private LyricsDuetColors() {
    }

    public static boolean isEnabled() {
        return Settings.LYRICS_DUET_COLORS_ENABLED.get();
    }

    public static boolean isSettingKey(@Nullable String key) {
        if (Settings.LYRICS_DUET_COLORS_ENABLED.key.equals(key)) {
            return true;
        }
        for (AgentRole role : AgentRole.values()) {
            if (settingFor(role).key.equals(key)) {
                return true;
            }
        }
        return false;
    }

    public static int paletteSignature() {
        return Objects.hash(
                Settings.LYRICS_DUET_COLOR_V1.get(),
                Settings.LYRICS_DUET_COLOR_V2.get(),
                Settings.LYRICS_DUET_COLOR_V3.get(),
                Settings.LYRICS_DUET_COLOR_GROUP.get());
    }

    public static void resetAllToDefaults() {
        Settings.LYRICS_DUET_COLORS_ENABLED.resetToDefault();
        for (AgentRole role : AgentRole.values()) {
            settingFor(role).resetToDefault();
        }
    }

    private static StringSetting settingFor(AgentRole role) {
        return switch (role) {
            case VOICE_1 -> Settings.LYRICS_DUET_COLOR_V1;
            case VOICE_2 -> Settings.LYRICS_DUET_COLOR_V2;
            case VOICE_3 -> Settings.LYRICS_DUET_COLOR_V3;
            case GROUP -> Settings.LYRICS_DUET_COLOR_GROUP;
        };
    }

    public static String defaultHex(AgentRole role) {
        return switch (role) {
            case VOICE_1 -> DEFAULT_V1_HEX;
            case VOICE_2 -> DEFAULT_V2_HEX;
            case VOICE_3 -> DEFAULT_V3_HEX;
            case GROUP -> DEFAULT_GROUP_HEX;
        };
    }

    public static int defaultColor(AgentRole role) {
        return parseHexOrDefault(defaultHex(role), 0xFFFFFFFF);
    }

    public static String savedHex(AgentRole role) {
        return formatRgbHex(savedColor(role));
    }

    public static int savedColor(AgentRole role) {
        return parseHexOrDefault(settingFor(role).get(), defaultColor(role));
    }

    public static void saveHex(AgentRole role, String hex) {
        settingFor(role).save(formatRgbHex(parseHexOrDefault(hex, defaultColor(role))));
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
     * a solo track whose every line happens to carry {@code v1} or {@code v1000}.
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
                nonCenteredAgents.add(agentId);
            }
        }
        return !nonCenteredAgents.isEmpty()
                && (nonCenteredAgents.size() >= 2 || hasCenteredAgent || hasDuetFlag);
    }

    /** Builds an active duet plan, or {@link DuetPlan#INACTIVE} in O(1) when disabled. */
    public static DuetPlan activePlanFor(@Nullable Lyrics lyrics, boolean swapped) {
        return isEnabled() ? planFor(lyrics, swapped) : DuetPlan.INACTIVE;
    }

    /** Builds a precomputed O(1)-lookup plan for {@code lyrics}. */
    public static DuetPlan planFor(@Nullable Lyrics lyrics, boolean swapped) {
        if (lyrics == null || lyrics.lines().isEmpty() || !isDuetSong(lyrics)) {
            return DuetPlan.INACTIVE;
        }
        List<LyricsLine> lines = lyrics.lines();
        int count = lines.size();
        int[] parentLeadByLine = new int[count];
        Map<String, Integer> nonNumericSlots = null;
        int nextSlot = 0;

        int lastLead = -1;
        for (int i = 0; i < count; i++) {
            LyricsLine line = lines.get(i);
            if (!line.isBG()) {
                lastLead = i;
            }
            parentLeadByLine[i] = line.isBG() ? lastLead : i;

            String agentId = normalizeAgentId(line.agentId());
            if (agentId != null && !LyricsLine.isCenteredAgentId(agentId)
                    && extractAgentNumber(agentId) < 0) {
                if (nonNumericSlots == null) {
                    nonNumericSlots = new HashMap<>();
                }
                if (!nonNumericSlots.containsKey(agentId)) {
                    nonNumericSlots.put(agentId, nextSlot++);
                }
            }
        }
        // Fallback for leading background vocals before the first lead line.
        int nextLead = -1;
        for (int i = count - 1; i >= 0; i--) {
            if (!lines.get(i).isBG()) {
                nextLead = i;
            } else if (parentLeadByLine[i] < 0) {
                parentLeadByLine[i] = nextLead;
            }
        }

        int[] colors;
        if (isEnabled()) {
            colors = new int[AgentRole.values().length];
            for (AgentRole role : AgentRole.values()) {
                colors[role.ordinal()] = savedColor(role) | 0xFF000000;
            }
        } else {
            colors = EMPTY_INT_ARRAY;
        }
        return new DuetPlan(lines, true, swapped, nonNumericSlots, parentLeadByLine, colors);
    }

    /**
     * Resolves the vocal role for {@code lineIndex}, returning {@code null} when the track is not
     * detected as a duet song.
     */
    @Nullable
    public static AgentRole resolveLineRole(@Nullable Lyrics lyrics, int lineIndex, boolean swapped) {
        return planFor(lyrics, swapped).roleForLine(lineIndex);
    }

    /**
     * Returns the opaque ARGB color for {@code lineIndex}, or {@code 0} when duet coloring is
     * disabled or the track is not a multi-agent song.
     */
    public static int resolveLineColorOrZero(@Nullable Lyrics lyrics, int lineIndex, boolean swapped) {
        if (!isEnabled()) {
            return 0;
        }
        return planFor(lyrics, swapped).colorForLine(lineIndex);
    }

    public static int toUnsungColor(int baseArgb) {
        int alpha = Math.round(LyricsColors.UNSUNG_ALPHA * 255f);
        return (alpha << 24) | (baseArgb & 0x00FFFFFF);
    }

    public static int toSecondaryColor(int baseArgb) {
        return (0x66 << 24) | (baseArgb & 0x00FFFFFF);
    }

    private static AgentRole mapNonCenteredAgentRole(
            @Nullable String agentId,
            boolean effectiveDuet,
            @Nullable Map<String, Integer> nonNumericSlots) {
        if (agentId == null) {
            return effectiveDuet ? AgentRole.VOICE_2 : AgentRole.VOICE_1;
        }
        int num = extractAgentNumber(agentId);
        if (num == 1) {
            return AgentRole.VOICE_1;
        }
        if (num == 2) {
            return AgentRole.VOICE_2;
        }
        if (num >= 3) {
            return AgentRole.VOICE_3;
        }
        Integer slot = nonNumericSlots != null ? nonNumericSlots.get(agentId) : null;
        if (slot == null || slot == 0) {
            return AgentRole.VOICE_1;
        }
        return slot == 1 ? AgentRole.VOICE_2 : AgentRole.VOICE_3;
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

    private static int extractAgentNumber(String agentId) {
        int idx = agentId.length();
        while (idx > 0 && Character.isDigit(agentId.charAt(idx - 1))) {
            idx--;
        }
        if (idx == agentId.length()) {
            return -1;
        }
        try {
            return Integer.parseInt(agentId.substring(idx));
        } catch (NumberFormatException ignored) {
            return -1;
        }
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
