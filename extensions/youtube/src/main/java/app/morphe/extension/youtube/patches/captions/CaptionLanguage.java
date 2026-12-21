/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;


import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;


public final class CaptionLanguage {
    public static final String VIDEO_LANGUAGE = "video";

    static boolean isVideoLanguage(String preference) {
        return VIDEO_LANGUAGE.equalsIgnoreCase(preference);
    }

    public static final int ORDER_LIMIT = 3;
    static final int MAX_TAG_LENGTH = 64;
    static final int MAX_ORDER_LENGTH = ORDER_LIMIT * (MAX_TAG_LENGTH + 1);
    private static final Pattern LANGUAGE_CODE_PATTERN = Pattern.compile("[a-z]{2,8}(-[A-Za-z0-9]{2,8})*");
    /**
     * Translation languages added if YouTube does not offer them.
     * Language codes are the codes YouTube uses for translations
     * (player translation languages of video FlcePQVkmM4, 2026-10-16).
     * Not all languages may be available for all videos.
     */
    static final List<String> TRANSLATION_LANGUAGES = List.of(
            "aa", "ab", "af", "ak", "am", "ar", "as", "ay", "az", "ba", "be", "bg", "bho", "bn",
            "bo", "br", "bs", "ca", "ceb", "co", "crs", "cs", "cy", "da", "de", "dv", "dz", "ee",
            "el", "en", "eo", "es", "et", "eu", "fa", "fi", "fil", "fj", "fo", "fr", "fy", "ga",
            "gaa", "gd", "gl", "gn", "gu", "gv", "ha", "haw", "hi", "hmn", "hr", "ht", "hu", "hy",
            "id", "ig", "is", "it", "iu", "iw", "ja", "jv", "ka", "kha", "kk", "kl", "km", "kn",
            "ko", "kri", "ku", "ky", "la", "lb", "lg", "ln", "lo", "lt", "lua", "luo", "lv", "mfe",
            "mg", "mi", "mk", "ml", "mn", "mr", "ms", "mt", "my", "ne", "new", "nl", "no", "nso",
            "ny", "oc", "om", "or", "os", "pa", "pam", "pl", "ps", "pt", "pt-PT", "qu", "rn", "ro",
            "ru", "rw", "sa", "sd", "sg", "si", "sk", "sl", "sm", "sn", "so", "sq", "sr", "ss",
            "st", "su", "sv", "sw", "ta", "te", "tg", "th", "ti", "tk", "tn", "to", "tr", "ts",
            "tt", "tum", "ug", "uk", "ur", "uz", "ve", "vi", "war", "wo", "xh", "yi", "yo",
            "zh-Hans", "zh-Hant", "zu"
    );

    // A fixed index of the advertised codes. Exact provider codes outrank canonical aliases.
    private static final Map<String, String> TRANSLATION_CODES;
    static {
        Map<String, String> codes = new HashMap<>();
        for (String code : TRANSLATION_LANGUAGES) codes.put(code.toLowerCase(Locale.ROOT), code);
        for (String code : TRANSLATION_LANGUAGES) codes.putIfAbsent(getLanguageKey(code), code);
        TRANSLATION_CODES = Map.copyOf(codes);
    }

    private static final String LEGACY = "legacy";
    private static final String OFF = "off";
    private CaptionLanguage() {}

    /** One row per language identity. Preserve the stored spelling for exact dialog selection. */
    public static List<String> pickerValues(List<String> selected) {
        var values = new LinkedHashMap<String, String>();
        for (String code : TRANSLATION_LANGUAGES) {
            values.put(normalizeLanguageCode(code), code);
        }
        for (String code : selected) {
            if (!"off".equals(code) && !"default".equals(code) && !VIDEO_LANGUAGE.equals(code)) {
                values.put(normalizeLanguageCode(code), code);
            }
        }
        return new ArrayList<>(values.values());
    }

    static List<String> legacyChoices(boolean preferred, String first, String second, String third) {
        if (preferred && OFF.equalsIgnoreCase(first)) return List.of();
        if (preferred && isVideoLanguage(first)) return List.of(first);
        return compact(List.of(first, second, third));
    }

    static List<String> parseOrder(String stored) {
        // Bound work on malformed imports as well as on the settings UI path.
        if (LEGACY.equals(stored) || stored.length() > MAX_ORDER_LENGTH) return List.of();
        return compact(List.of(stored.split(",")));
    }

    private static List<String> compact(List<String> values) {
        List<String> order = new ArrayList<>(ORDER_LIMIT);
        for (String value : values) {
            String tag = normalizeLanguageCode(value);
            if (!tag.isEmpty() && tag.length() <= MAX_TAG_LENGTH && !OFF.equals(tag) && !order.contains(tag)) {
                if (order.size() == ORDER_LIMIT) break;
                order.add(tag);
            }
        }
        return order;
    }

    static boolean isAppLanguage(String preference) {
        return "default".equalsIgnoreCase(preference);
    }

    static boolean hasSecondaryPreference(String preference) {
        return isAppLanguage(preference) || isVideoLanguage(preference)
                || translationLanguage(preference) != null;
    }

    @Nullable
    static String secondaryTranslationTarget(String preference, Locale appLocale) {
        String target = isAppLanguage(preference) ? appLocale.stripExtensions().toLanguageTag() : preference;
        String language = translationLanguage(target);
        return language == null ? null : getLanguageKey(language);
    }

    static List<String> orderedTargets(Locale appLocale, List<String> order) {
        List<String> targets = new ArrayList<>(ORDER_LIMIT);
        for (String preference : order) {
            if (OFF.equalsIgnoreCase(preference)) continue;
            String tag = isAppLanguage(preference) ? appLocale.stripExtensions().toLanguageTag() : preference;
            String target = normalizeLanguageCode(tag);
            if (!target.isEmpty() && !"und".equals(target) && !targets.contains(target)) targets.add(target);
        }
        return targets;
    }

    static boolean matchesSourceLanguage(String source, @Nullable String metadata) {
        String first = normalizeLanguageCode(source);
        String second = normalizeLanguageCode(metadata);
        // Generic metadata may describe a qualified source, but two distinct qualified
        // tags cannot identify the same track merely because they share a translation target.
        return sameLanguage(first, second) || (first.indexOf('-') < 0 || second.indexOf('-') < 0)
                && matchRank(first, second) >= 2;
    }

    /** Exact tags outrank compatible equivalents, generic tags, and other regional variants. */
    static int matchRank(@Nullable String candidate, String target) {
        String first = normalizeLanguageCode(candidate);
        String second = normalizeLanguageCode(target);
        if (first.isEmpty() || second.isEmpty()) return 0;
        if (first.equals(second)) return 4;

        int firstBaseEnd = first.indexOf('-');
        int secondBaseEnd = second.indexOf('-');
        if (firstBaseEnd < 0) firstBaseEnd = first.length();
        if (secondBaseEnd < 0) secondBaseEnd = second.length();
        if (firstBaseEnd != secondBaseEnd || !first.regionMatches(0, second, 0, firstBaseEnd)) return 0;

        Locale candidateLocale = Locale.forLanguageTag(first);
        Locale targetLocale = Locale.forLanguageTag(second);
        String base = candidateLocale.getLanguage();
        if (base.isEmpty()) return 0;

        String candidateScript = candidateLocale.getScript();
        String targetScript = targetLocale.getScript();
        if (!candidateScript.isEmpty() && !targetScript.isEmpty() && !candidateScript.equals(targetScript)) return 0;

        if ("zh".equals(base) || "pt".equals(base)) {
            if (getLanguageKey(first).equals(getLanguageKey(second))) return 3;
            // Retain a bare fallback, but never substitute an explicit opposing variant.
            if (!first.equals(base) && !second.equals(base)) return 0;
        }
        if (!candidateScript.isEmpty() && candidateScript.equals(targetScript)) return 3;
        return first.equals(base) || second.equals(base) ? 2 : 1;
    }
    /**
     * @return Translation languages. If the selected language is an alias of a language
     *         then the alias is used instead, so the selection is kept.
     */
    public static String[] translationLanguages(String selected) {
        String[] codes = TRANSLATION_LANGUAGES.toArray(new String[0]);
        String canonical = translationLanguage(selected);
        for (int i = 0; i < codes.length; i++) {
            if (codes[i].equals(canonical)) {
                codes[i] = selected;
                break;
            }
        }
        return codes;
    }

    public static String translationLanguageName(String language, Locale locale) {
        String code = translationLanguage(language);
        if (code == null) code = language;
        // YouTube's generic pt target is Brazilian Portuguese.
        return Locale.forLanguageTag("pt".equals(code) ? "pt-BR" : code).getDisplayName(locale);
    }

    /**
     * @return The name of a language in that language, such as Svenska.
     */
    public static String nativeLanguageName(String language) {
        Locale locale = Locale.forLanguageTag(normalizeLanguageCode(language));
        String name = locale.getDisplayName(locale);
        if (name.isEmpty()) return language;
        // Title case and not upper case, which has other letters in some alphabets such as Georgian.
        final int first = name.codePointAt(0);
        return new StringBuilder(name.length())
                .appendCodePoint(Character.toTitleCase(first))
                .append(name, Character.charCount(first), name.length())
                .toString();
    }

    /**
     * @return Names a language is searched by, whatever language its label is in:
     *         its English name and its own name.
     */
    public static String searchTerms(String language) {
        return translationLanguageName(normalizeLanguageCode(language), Locale.ENGLISH)
                + '\n' + nativeLanguageName(language);
    }

    static boolean isLanguageCode(String language) {
        return LANGUAGE_CODE_PATTERN.matcher(language).matches();
    }

    @Nullable
    static String translationLanguage(@Nullable String language) {
        if (language == null || !isLanguageCode(language)) return null;
        String exact = TRANSLATION_CODES.get(language.toLowerCase(Locale.ROOT));
        return exact != null ? exact : TRANSLATION_CODES.get(getLanguageKey(language));
    }

    /** Canonical aliases while retaining the region/script for exact track selection. */
    public static String normalizeLanguageCode(@Nullable String languageCode) {
        if (languageCode == null) return "";
        String code = languageCode.trim().replace('_', '-').toLowerCase(Locale.ROOT);
        final int dash = code.indexOf('-');
        String primary = dash < 0 ? code : code.substring(0, dash);
        String canonical = switch (primary) {
            case "iw" -> "he";
            case "in" -> "id";
            case "ji" -> "yi";
            case "tl" -> "fil";
            case "nb" -> "no";
            default -> primary;
        };
        return primary.equals(canonical) ? code : canonical + code.substring(primary.length());
    }

    /**
     * Whether two tags identify the same caption language. Regions and scripts stay distinct
     * (en-US and en-GB, sr-Latn and sr-Cyrl), except aliases of one Chinese script (zh, zh-CN and zh-Hans).
     */
    static boolean sameLanguage(@Nullable String first, @Nullable String second) {
        String firstTag = normalizeLanguageCode(first);
        String secondTag = normalizeLanguageCode(second);
        if (firstTag.isEmpty() || secondTag.isEmpty()) return false;
        if (firstTag.equals(secondTag)) return true;
        return isChinese(firstTag) && isChinese(secondTag)
                && getLanguageKey(firstTag).equals(getLanguageKey(secondTag));
    }

    private static boolean isChinese(String tag) {
        return "zh".equals(tag) || tag.startsWith("zh-");
    }

    /**
     * @return Key that is the same for all codes of a language.
     */
    public static String getLanguageKey(String languageCode) {
        String code = normalizeLanguageCode(languageCode);
        final int dash = code.indexOf('-');
        String primary = dash < 0 ? code : code.substring(0, dash);
        switch (primary) {
            // Traditional and Simplified Chinese are different translations.
            case "zh":
                // Script takes priority over region. A generic tag is Simplified Chinese.
                if (code.contains("-hant")) return "zh-hant";
                if (code.contains("-hans")) return "zh-hans";
                if (code.endsWith("-tw") || code.endsWith("-hk") || code.endsWith("-mo")) return "zh-hant";
                if (dash < 0 || code.endsWith("-cn") || code.endsWith("-sg")) return "zh-hans";
                return code;
            // YouTube translates to Brazilian (pt) and European (pt-PT) Portuguese.
            case "pt":
                return code.endsWith("-pt") ? "pt-pt" : "pt";
            default:
                return primary;
        }
    }
}
