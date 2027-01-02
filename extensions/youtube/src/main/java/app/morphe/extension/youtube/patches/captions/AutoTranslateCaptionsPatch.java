/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/3754
 * https://github.com/MorpheApp/morphe-patches/pull/3891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.patches.BaseVideoInformation.isVideoId;

import androidx.annotation.Nullable;

import java.io.File;
import java.net.URI;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static app.morphe.extension.shared.StringRef.str;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.FormattedString;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.TextRun;
import app.morphe.extension.shared.innertube.Offline.OfflineCaptionTrack;
import app.morphe.extension.shared.innertube.Offline.OfflineCaptionTracklist;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.UrlEncoding;
import app.morphe.extension.shared.translation.TranslationLanguages;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class AutoTranslateCaptionsPatch {

    /**
     * Interface to use obfuscated methods.
     */
    public interface CaptionTrackInterface extends PreferredCaptionLanguagePatch.CaptionTrackInterface {
        // Methods are added during patching.

        String patch_getUrl();

        /**
         * @return A copy of this track with the given values.
         */
        CaptionTrackInterface patch_copyTranslation(String languageCode, String url,
                                                    String vssId, CharSequence label);
    }

    private static final Pattern SOURCE_LANGUAGE = Pattern.compile("[A-Za-z]{2,8}(-[A-Za-z0-9]{2,8})*");
    private static final Pattern SOURCE_VSS = Pattern.compile("a?\\.[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*");
    private static final Pattern VSS_ID_SUFFIX_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,128}");

    /** Gate the repair before native lookups, including count-only calls. */
    public static boolean expandTranslations() {
        return CaptionsActive.captions() && Settings.AUTO_TRANSLATE_ADDITIONAL_LANGUAGES.get();
    }

    static List<CaptionTrackInterface> addTranslationLanguages(List<CaptionTrackInterface> tracks,
            @Nullable PreferredCaptionLanguagePatch.CaptionTrackInterface source, Locale locale, String suffix) {
        if (tracks.isEmpty()) return tracks;

        // Native targets can come from different audio tracks. Never choose an edition by list order.
        CaptionTrackInterface template = tracks.get(0);
        TranslationTarget first = translationTarget(template);
        if (first == null) return tracks;
        Set<String> existingLanguages = new HashSet<>();
        existingLanguages.add(CaptionLanguage.getLanguageKey(template.patch_getLanguageCode()));
        String preferred = null;
        boolean mixed = false;
        for (int i = 1; i < tracks.size(); i++) {
            CaptionTrackInterface track = tracks.get(i);
            TranslationTarget next = translationTarget(track);
            if (next == null || !first.sameVideoOrTemplate(next)) return tracks;
            if (first.video != null && !first.sameSource(next)) {
                if (!mixed) {
                    if (!(source instanceof CaptionTrackInterface input) || isTranslationTrack(input)) return tracks;
                    preferred = sourceIdentity(input);
                    if (preferred == null) return tracks;
                    mixed = true;
                }
                if (preferred.equals(next.source)) {
                    template = track;
                    first = next;
                }
            }
            existingLanguages.add(CaptionLanguage.getLanguageKey(track.patch_getLanguageCode()));
        }
        if (mixed && !preferred.equals(first.source)) return tracks;
        String templateCode = template.patch_getLanguageCode();
        String templateUrl = template.patch_getUrl();
        final int targetAt = first.targetOffset;
        String vssId = template.patch_getVssId();
        String vssIdPrefix = vssId.substring(0, vssId.length() - templateCode.length());
        String urlPrefix = templateUrl.substring(0, targetAt);
        String urlSuffix = templateUrl.substring(targetAt + templateCode.length());
        String sourceKey = CaptionLanguage.getLanguageKey(first.sourceLanguage);

        List<CaptionTrackInterface> result = new ArrayList<>(tracks);
        for (String code : TranslationLanguages.CODES) {
            // Never ask YouTube to auto-translate a source into itself.
            String key = CaptionLanguage.getLanguageKey(code);
            if (key.equals(sourceKey)) continue;
            if (existingLanguages.add(key)) {
                String name = CaptionLanguage.translationLanguageName(code, locale) + suffix;
                result.add(template.patch_copyTranslation(
                        code, urlPrefix + code + urlSuffix, vssIdPrefix + code, name));
            }
        }
        return result.size() == tracks.size() ? tracks : sortTranslationTracks(result, locale);
    }

    static List<CaptionTrackInterface> prioritize(List<CaptionTrackInterface> tracks,
            List<String> favorites, String recent) {
        Set<String> priorities = CaptionLanguageChoices.menuPriorities(favorites, recent);
        if (priorities.isEmpty() || tracks.size() < 2) return tracks;

        List<CaptionTrackInterface> result = new ArrayList<>(tracks.size());
        boolean[] promoted = new boolean[tracks.size()];
        for (String priority : priorities) {
            int best = -1;
            int bestRank = 1;
            for (int i = 0; i < tracks.size(); i++) {
                CaptionTrackInterface track = tracks.get(i);
                if (track == null) continue;
                final int rank = CaptionLanguage.matchRank(track.patch_getLanguageCode(), priority);
                if (rank > bestRank) {
                    best = i;
                    bestRank = rank;
                }
            }
            if (best >= 0 && !promoted[best]) {
                promoted[best] = true;
                result.add(tracks.get(best));
            }
        }
        if (result.isEmpty()) return tracks;
        for (int i = 0; i < tracks.size(); i++) {
            if (!promoted[i]) result.add(tracks.get(i));
        }
        return result;
    }

    private static List<CaptionTrackInterface> sortTranslationTracks(List<CaptionTrackInterface> result, Locale locale) {
        Collator collator = Collator.getInstance(locale);
        collator.setStrength(Collator.SECONDARY);
        collator.setDecomposition(Collator.CANONICAL_DECOMPOSITION);
        // Track toString() is the displayed name.
        result.sort((a, b) -> collator.compare(a.toString(), b.toString()));

        return result;
    }

    /** Keep YouTube's native menu construction and its other availability checks. */
    public static int getTranslationCount(int nativeCount,
            @Nullable List<? extends PreferredCaptionLanguagePatch.CaptionTrackInterface> directTracks,
            @Nullable PreferredCaptionLanguagePatch.CaptionTrackInterface defaultSource) {
        try {
            return findFallbackSource(directTracks, defaultSource) == null ? nativeCount : 1;
        } catch (Exception ex) {
            Logger.printException(() -> "getTranslationCount failure", ex);
            return nativeCount;
        }
    }

    /** Called by the manager adapter, not recursively from either native list getter. */
    @Nullable
    public static List<CaptionTrackInterface> restoreTranslationTracks(@Nullable List<CaptionTrackInterface> tracks,
            @Nullable List<? extends PreferredCaptionLanguagePatch.CaptionTrackInterface> directTracks,
            @Nullable PreferredCaptionLanguagePatch.CaptionTrackInterface defaultSource) {
        if (tracks == null) return null;
        try {
            if (!tracks.isEmpty()) {
                return addTranslationLanguages(tracks, defaultSource, Requester.getAppLocale(), additionalLabelSuffix());
            }
            return restoreTranslationTracks(tracks, directTracks, defaultSource, Requester.getAppLocale(), additionalLabelSuffix());
        } catch (Exception ex) {
            Logger.printException(() -> "restoreTranslationTracks failure", ex);
            return tracks;
        }
    }

    @Nullable
    static List<CaptionTrackInterface> restoreTranslationTracks(@Nullable List<CaptionTrackInterface> tracks,
            @Nullable List<? extends PreferredCaptionLanguagePatch.CaptionTrackInterface> directTracks,
            @Nullable PreferredCaptionLanguagePatch.CaptionTrackInterface defaultSource, Locale locale, String suffix) {
        if (tracks == null || !tracks.isEmpty()) return tracks;
        CaptionTrackInterface source = findFallbackSource(directTracks, defaultSource);
        if (source == null) return tracks;
        String url = source.patch_getUrl();
        int fragment = url.indexOf('#');
        if (fragment < 0) fragment = url.length();
        String prefix = url.substring(0, fragment) + "&tlang=";
        String tail = url.substring(fragment);
        String vss = "t" + source.patch_getVssId() + ".";
        String key = CaptionLanguage.getLanguageKey(source.patch_getLanguageCode());
        List<CaptionTrackInterface> result = new ArrayList<>(TranslationLanguages.CODES.size());
        for (String language : TranslationLanguages.CODES) {
            if (key.equals(CaptionLanguage.getLanguageKey(language))) continue;
            String name = CaptionLanguage.translationLanguageName(language, locale);
            result.add(source.patch_copyTranslation(language, prefix + language + tail, vss + language,
                    (name.isEmpty() ? language : name) + suffix));
        }
        return result.isEmpty() ? tracks : sortTranslationTracks(result, locale);
    }

    /** Injection point for the Auto-translate menu. */
    @Nullable
    public static List<CaptionTrackInterface> prioritizeMenuTracks(@Nullable List<CaptionTrackInterface> tracks) {
        if (!CaptionsActive.captions()) return tracks;
        if (tracks == null || tracks.size() < 2) return tracks;
        try {
            List<String> favorites = CaptionLanguageChoices.favorites();
            String recent = Settings.CAPTION_SHOW_RECENT_LANGUAGES.get() ? Settings.CAPTION_RECENT_LANGUAGES.get() : "";
            if (favorites.isEmpty() && recent.isEmpty()) return tracks;
            return prioritize(tracks, favorites, recent);
        } catch (Exception ex) {
            Logger.printException(() -> "prioritizeMenuTracks failure", ex);
            return tracks;
        }
    }

    /**
     * Prefer the original track YouTube uses for translations (or its default
     * caption track) when available; otherwise, preserve the original order.
     */
    @Nullable
    static CaptionTrackInterface findFallbackSource(
            @Nullable List<? extends PreferredCaptionLanguagePatch.CaptionTrackInterface> tracks,
            @Nullable PreferredCaptionLanguagePatch.CaptionTrackInterface defaultSource) {
        if (tracks == null) return null;
        CaptionTrackInterface first = null, preferred = null;
        String video = null;
        boolean mixedSources = false;
        for (PreferredCaptionLanguagePatch.CaptionTrackInterface track : tracks) {
            if (track == null) return null;
            String code = track.patch_getLanguageCode();
            if (PreferredCaptionLanguagePatch.DISABLE_OPTION.equals(code)
                    || PreferredCaptionLanguagePatch.AUTO_TRANSLATE_OPTION.equals(code)) continue;
            if (!(track instanceof CaptionTrackInterface candidate)) return null;
            if (isOfflineTranslation(candidate)) continue;
            String identity = originalVideoId(candidate);
            if (identity == null || video != null && !video.equals(identity)) return null;
            video = identity;
            if (first == null) first = candidate;
            else if (!first.patch_getVssId().equals(candidate.patch_getVssId())
                    || !first.patch_getUrl().equals(candidate.patch_getUrl())) mixedSources = true;
            if (defaultSource instanceof CaptionTrackInterface nativeDefault
                    && candidate.patch_getVssId().equals(nativeDefault.patch_getVssId())
                    && candidate.patch_getUrl().equals(nativeDefault.patch_getUrl())) preferred = candidate;
        }
        return preferred != null ? preferred : mixedSources ? null : first;
    }

    /** Shared language list used by the download-audio preference. */
    public static String[] translationLanguages(String selected) {
        return CaptionLanguage.translationLanguages(selected);
    }

    private static String additionalLabelSuffix() {
        return " · " + str("morphe_caption_additional_target");
    }

    @Nullable
    static CaptionTrackInterface createTranslation(@Nullable CaptionTrackInterface source, @Nullable String language, Locale locale) {
        if (source == null || language == null || !CaptionLanguage.isLanguageCode(language)
                || originalVideoId(source) == null
                || CaptionLanguage.getLanguageKey(language).equals(CaptionLanguage.getLanguageKey(source.patch_getLanguageCode()))) return null;
        String url = source.patch_getUrl();
        String name = CaptionLanguage.translationLanguageName(language, locale);
        return source.patch_copyTranslation(language, translatedUrl(url, language),
                "t" + source.patch_getVssId() + "." + language, name.isEmpty() ? language : name);
    }

    private static String translatedUrl(String url, String language) {
        int fragment = url.indexOf('#');
        if (fragment < 0) fragment = url.length();
        return url.substring(0, fragment) + "&tlang=" + language + url.substring(fragment);
    }

    private static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static void addOfflineTranslation(String videoId, OfflineCaptionTracklist.Builder tracks) {
        if (!isPatchIncluded() || !CaptionsActive.captions()) return;
        try {
            var order = CaptionLanguageChoices.preferredOrder();
            if (!order.isEmpty()) addOfflineTranslation(videoId, tracks, order, Requester.getAppLocale());
        } catch (RuntimeException ex) {
            Logger.printException(() -> "Could not add translated captions to download", ex);
        }
    }

    /** The downloader sees every audio track, even when another video is playing. */
    static void addOfflineTranslation(String videoId, OfflineCaptionTracklist.Builder tracks,
                                      List<String> order, Locale locale) {
        int count = tracks.getCaptionTracksCount();
        if (count == 0 || tracks.getAudioTracksCount() == 0) return;
        var targets = CaptionLanguage.orderedTargets(locale, order);
        String target = null;
        for (String preference : targets) {
            if (CaptionLanguage.isVideoLanguage(preference)) return;
            if (target == null) target = CaptionLanguage.translationLanguage(preference);
        }
        if (target == null) return;

        Map<Integer, Integer> translations = new HashMap<>();
        for (int i = 0; i < tracks.getAudioTracksCount(); i++) {
            var audio = tracks.getAudioTracks(i);
            int index = offlineSource(tracks, count, i, targets, target);
            if (index < 0) continue;
            var source = tracks.getCaptionTracks(index);
            if (audio.getHasForcedTrack() && audio.getForcedCaptionTrackIndex() == index) continue;
            if (source.getVssId().startsWith("a.") ? !"asr".equals(source.getKind()) : !source.getKind().isEmpty()) continue;
            if (!videoId.equals(originalVideoId(source.getLanguageCode(), source.getVssId(), source.getBaseUrl()))
                    || CaptionLanguage.getLanguageKey(target).equals(CaptionLanguage.getLanguageKey(source.getLanguageCode()))) continue;

            // Multiple audio tracks can share the same source. Only append one copy.
            Integer translated = translations.get(index);
            if (translated == null) {
                translated = tracks.getCaptionTracksCount();
                String name = CaptionLanguage.translationLanguageName(target, locale);
                tracks.addCaptionTracks(OfflineCaptionTrack.newBuilder()
                        .setBaseUrl(translatedUrl(source.getBaseUrl(), target))
                        .setVssId("t" + source.getVssId() + "." + target)
                        .setLanguageCode(target)
                        .setName(FormattedString.newBuilder().addRuns(TextRun.newBuilder().setText(name))));
                translations.put(index, translated);
            }
            tracks.setAudioTracks(i, audio.toBuilder().addCaptionTrackIndices(translated));
        }
    }

    /** Mirrors the player's translation source order within the selected audio, never catalog order. */
    private static int offlineSource(OfflineCaptionTracklist.Builder tracks, int count, int audioIndex,
                                     List<String> targets, String target) {
        var audio = tracks.getAudioTracks(audioIndex);
        var direct = audio.getCaptionTrackIndicesList();
        if (direct.isEmpty()) return -1;
        for (int index : direct) {
            if (index < 0 || index >= count) return -1;
            String language = tracks.getCaptionTracks(index).getLanguageCode();
            for (String preference : targets) {
                if (CaptionLanguage.matchRank(language, preference) > 0) return -1;
            }
        }
        for (var language : tracks.getTranslationLanguagesList()) {
            if (!target.equalsIgnoreCase(language.getLanguageCode())) continue;
            if (language.getExcludedAudioIndicesList().contains(audioIndex)) return -1;
            for (int index : language.getSourceIndicesList()) {
                if (direct.contains(index)) return index;
            }
        }
        for (int index : tracks.getTranslationSourceIndicesList()) {
            if (direct.contains(index)) return index;
        }
        if (audio.getHasDefaultTrack() && direct.contains(audio.getDefaultCaptionTrackIndex())) {
            return audio.getDefaultCaptionTrackIndex();
        }
        return direct.size() == 1 ? direct.get(0) : -1;
    }

    /** Only a download has a translation in its direct tracks, see {@link #addOfflineTranslation}. */
    static boolean hasOfflineTranslation(
            @Nullable List<? extends PreferredCaptionLanguagePatch.CaptionTrackInterface> directTracks) {
        if (directTracks == null) return false;
        for (var track : directTracks) {
            if (track instanceof CaptionTrackInterface input && isOfflineTranslation(input)) return true;
        }
        return false;
    }

    private static boolean isOfflineTranslation(CaptionTrackInterface track) {
        String vss = track.patch_getVssId();
        return vss != null && vss.startsWith("t") && isTranslationTrack(track);
    }

    /**
     * YouTube often refuses to translate captions. The download then has no file of the translation,
     * but its saved player response still lists it.
     */
    static boolean isUnsavedOfflineTranslation(@Nullable PreferredCaptionLanguagePatch.CaptionTrackInterface track) {
        if (!(track instanceof CaptionTrackInterface input) || !isOfflineTranslation(input)) return false;
        String videoId = CaptionOriginalLanguage.videoId(input);
        return videoId != null && isCaptionFileMissing(
                new File(Utils.getContext().getFilesDir(), "offline"), videoId, input.patch_getLanguageCode());
    }

    /**
     * The app saves captions as "account/data/videos/videoId/subtitles/language_hash".
     *
     * @return If captions of the video are saved, but none in the language.
     */
    static boolean isCaptionFileMissing(File offlineFolder, String videoId, String language) {
        File[] accounts = offlineFolder.listFiles();
        if (accounts == null) return false;
        boolean missing = false;
        for (File account : accounts) {
            String[] files = new File(account, "data/videos/" + videoId + "/subtitles").list();
            if (files == null) continue;
            for (String file : files) {
                if (file.startsWith(language + "_")) return false;
            }
            missing = true;
        }
        return missing;
    }

    /** ASR processing shares the same canonical URL validation as native translation tracks. */
    static boolean isAutomaticCaption(@Nullable String vss, @Nullable String url) {
        if (vss == null) return false;
        Map<String, String> fields = captionParameters(url);
        if (fields == null || !"asr".equals(fields.get("kind"))) return false;
        String target = fields.get("tlang");
        if (target != null) {
            if (!CaptionLanguage.isLanguageCode(target) || !vss.startsWith("ta.")
                    || !vss.endsWith("." + target)) return false;
            vss = vss.substring(1, vss.length() - target.length() - 1);
        }
        return vss.startsWith("a.") && matchesVss(vss, fields.get("lang"));
    }

    /**
     * @return Validated identity shared by the original and the translated forms of a source.
     */
    @Nullable
    static String sourceIdentity(@Nullable CaptionTrackInterface track) {
        if (track == null) return null;
        return sourceIdentity(track, captionParameters(track.patch_getUrl()));
    }

    @Nullable
    static String sourceIdentity(CaptionTrackInterface track,
            @Nullable Map<String, String> fields) {
        String lang = fields == null ? null : fields.get("lang");
        if (fields == null
                || !isVideoId(fields.get("v"))
                || lang == null
                || !SOURCE_LANGUAGE.matcher(lang).matches()) {
            return null;
        }

        String vss = track.patch_getVssId();
        if (vss == null) return null;

        String translated = fields.get("tlang");
        if (translated != null) {
            if (CaptionLanguage.translationLanguage(translated) == null
                    || !translated.equals(track.patch_getLanguageCode())
                    || !vss.startsWith("t")
                    || !vss.endsWith("." + translated)) {
                return null;
            }
            vss = vss.substring(1, vss.length() - translated.length() - 1);
        } else if (!CaptionLanguage.matchesSourceLanguage(lang, track.patch_getLanguageCode())) {
            return null;
        }
        if (!matchesVss(vss, lang)) return null;
        final boolean asr = vss.startsWith("a.");
        String kind = fields.get("kind");
        if (asr ? !"asr".equals(kind) : kind != null && !kind.isEmpty()) return null;

        String name = fields.get("name");
        String variant = fields.get("variant");
        return fields.get("v") + "|" + vss + "|" + nativeTag(lang)
                + "|" + (name == null ? "-1:" : name.length() + ":" + name)
                + "|" + (variant == null ? "-1:" : variant.length() + ":" + variant);
    }

    static String nativeTag(String language) {
        return language.replace('_', '-').toLowerCase(Locale.ROOT);
    }

    /** The parser can lack a language parameter. Source acquisition additionally requires it. */
    static boolean matchesVss(String vss, @Nullable String language) {
        if (!SOURCE_VSS.matcher(vss).matches()) return false;
        final int begin = vss.startsWith("a.") ? 2 : 1;
        final int end = vss.indexOf('.', begin);
        return language == null || CaptionLanguage.matchesSourceLanguage(language,
                vss.substring(begin, end < 0 ? vss.length() : end));
    }

    /**
     * @return If the track is a translation of another track, according to its validated url.
     */
    static boolean isTranslationTrack(CaptionTrackInterface track) {
        Map<String, String> parameters = captionParameters(track.patch_getUrl());
        return parameters != null && parameters.containsKey("tlang");
    }

    @Nullable
    public static URI timedTextUri(@Nullable String url) {
        if (url == null) return null;
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null
                    || !("youtube.com".equalsIgnoreCase(host)
                    || host.toLowerCase(Locale.ROOT).endsWith(".youtube.com"))
                    || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                    || !"/api/timedtext".equals(uri.getRawPath())) return null;
            return uri;
        } catch (IllegalArgumentException ex) {
            Logger.printDebug(() -> "Invalid timed text URL");
            return null;
        }
    }

    /** Keep YouTube URL validation shared by original and native translated tracks. */
    @Nullable
    static Map<String, String> captionParameters(@Nullable String url) {
        if (url == null) return null;
        try {
            URI uri = timedTextUri(url);
            if (uri == null || uri.getRawQuery() == null) return null;
            Map<String, String> fields = new HashMap<>();
            for (String part : uri.getRawQuery().split("&", -1)) {
                int split = part.indexOf('=');
                String rawKey = split < 0 ? part : part.substring(0, split);
                String key = UrlEncoding.decode(rawKey);
                switch (key) {
                    case "v", "lang", "kind", "name", "tlang", "variant" -> { }
                    default -> { continue; }
                }
                if (!key.equals(rawKey) || fields.containsKey(key)) return null;
                fields.put(key, UrlEncoding.decode(split < 0 ? "" : part.substring(split + 1)));
            }
            return fields;
        } catch (IllegalArgumentException ex) {
            Logger.printDebug(() -> "Invalid caption url: " + ex.getClass().getSimpleName());
            return null;
        }
    }

    private record TranslationTarget(@Nullable String video, String sourceLanguage, int targetOffset,
                                     @Nullable String unboundTemplate, @Nullable String source) {
        boolean sameSource(TranslationTarget other) {
            return source != null ? source.equals(other.source)
                    : other.source == null && unboundTemplate.equals(other.unboundTemplate);
        }

        boolean sameVideoOrTemplate(TranslationTarget other) {
            return video != null ? video.equals(other.video)
                    : other.video == null && unboundTemplate.equals(other.unboundTemplate);
        }
    }

    /** A catalog without video IDs may expand only when every signed template differs solely by target. */
    @Nullable private static TranslationTarget translationTarget(@Nullable CaptionTrackInterface track) {
        if (track == null) return null;
        String code = track.patch_getLanguageCode();
        String vss = track.patch_getVssId();
        if (code == null || !CaptionLanguage.isLanguageCode(code)
                || vss == null || !vss.startsWith("t") || !vss.endsWith("." + code)) return null;
        String url = track.patch_getUrl();
        Map<String, String> fields = captionParameters(url);
        if (fields == null || !code.equals(fields.get("tlang"))) return null;
        String sourceLanguage = fields.get("lang"), video = fields.get("v");
        if (sourceLanguage == null || !CaptionLanguage.isLanguageCode(sourceLanguage)
                || video != null && !VSS_ID_SUFFIX_PATTERN.matcher(video).matches()) return null;
        String sourceVss = vss.substring(1, vss.length() - code.length() - 1);
        if (!originalVss(sourceVss, "a." + sourceLanguage)
                && !originalVss(sourceVss, "." + sourceLanguage)) return null;
        int target = targetValueOffset(url, code);
        if (target < 0) return null;
        String source = video == null ? null : sourceIdentity(track, fields);
        String unbound = source == null ? sourceVss + "|" + url.substring(0, target) + '\0'
                + url.substring(target + code.length()) : null;
        return new TranslationTarget(video, sourceLanguage, target, unbound, source);
    }

    /** Reject duplicate, encoded or fragment-only target fields before replacing signed URLs. */
    private static int targetValueOffset(@Nullable String url, @Nullable String language) {
        if (url == null || language == null) return -1;
        int question = url.indexOf('?');
        if (question < 0) return -1;
        int fragment = url.indexOf('#', question + 1);
        int end = fragment < 0 ? url.length() : fragment, found = -1;
        for (int offset = question + 1; offset < end;) {
            int next = url.indexOf('&', offset);
            if (next < 0 || next > end) next = end;
            String parameter = url.substring(offset, next);
            int equal = parameter.indexOf('=');
            String rawKey = equal < 0 ? parameter : parameter.substring(0, equal);
            try {
                if ("tlang".equals(UrlEncoding.decode(rawKey))) {
                    if (found >= 0 || !rawKey.equals("tlang")
                            || !parameter.equals("tlang=" + language)) return -1;
                    found = offset + "tlang=".length();
                }
            } catch (IllegalArgumentException ex) {
                Logger.printDebug(() -> "Invalid caption url parameter: " + ex.getClass().getSimpleName());
                return -1;
            }
            offset = next + 1;
        }
        return found;
    }

    /** Validate identity without decoding or re-encoding signed URL bytes. */
    @Nullable
    private static String originalVideoId(@Nullable CaptionTrackInterface source) {
        if (source == null) return null;
        return originalVideoId(source.patch_getLanguageCode(), source.patch_getVssId(), source.patch_getUrl());
    }

    @Nullable
    private static String originalVideoId(@Nullable String language, @Nullable String vss, @Nullable String url) {
        if (language == null || !CaptionLanguage.isLanguageCode(language)) return null;
        boolean asr = originalVss(vss, "a." + language);
        if (!asr && !originalVss(vss, "." + language)) return null;
        Map<String, String> parameters = captionParameters(url);
        if (parameters == null || parameters.containsKey("tlang")) return null;
        String video = parameters.get("v"), sourceLanguage = parameters.get("lang");
        String kind = parameters.get("kind");
        return isVideoId(video)
                && sourceLanguage != null && CaptionLanguage.isLanguageCode(sourceLanguage)
                && CaptionLanguage.getLanguageKey(language).equals(CaptionLanguage.getLanguageKey(sourceLanguage))
                && CaptionLanguage.matchesSourceLanguage(language, sourceLanguage)
                && (asr ? "asr".equals(kind) : kind == null || kind.isEmpty())
                ? video : null;
    }

    private static boolean originalVss(@Nullable String value, String prefix) {
        return value != null && (value.equals(prefix) || value.startsWith(prefix + ".")
                && VSS_ID_SUFFIX_PATTERN.matcher(value.substring(prefix.length() + 1)).matches());
    }
}
