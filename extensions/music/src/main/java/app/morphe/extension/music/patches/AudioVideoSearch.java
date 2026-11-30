/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.icu.text.Transliterator;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import org.json.JSONException;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.utils.CharactersConverter;
import app.morphe.extension.music.shared.VideoInformation;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.AUDIO_TYPE;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.OFFICIAL_MUSIC_TYPE;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.USER_MUSIC_TYPE;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.VIDEO_TYPE;

/** Matches recordings without depending on either the player or the queue. */
final class AudioVideoSearch {
    enum Direction { VIDEO, AUDIO }
    enum Status {
        FOUND, NO_MATCH, PARTIAL_NO_MATCH, UNPLAYABLE, AUTH_REQUIRED, NETWORK_ERROR, HTTP_ERROR, CLIENT_ERROR,
        RESPONSE_TOO_LARGE, INVALID_JSON, SCHEMA_ERROR, TIMEOUT,
        METADATA_MISSING, BUDGET_EXHAUSTED, CANCELLED
    }

    enum Source { MORPHE, MUSIC, YOUTUBE }

    record Result(Status status, @Nullable String videoId, @Nullable SmartVideoCache.Mapping evidence) {
        Result(Status status, @Nullable String videoId) {
            this(status, videoId, null);
        }
    }

    record Artist(String name, String channelId) {
    }

    record Recording(String id, String title, List<Artist> artists, String album, String albumId,
                     String channel, String channelId, boolean verifiedChannel,
                     String type, long durationMs, boolean musicCategory) {
        Recording withFallback(@Nullable Recording fallback) {
            if (fallback == null) return this;
            boolean ownChannel = !channelId.isEmpty();
            boolean otherChannel = !fallback.channelId.isEmpty();
            return new Recording(id, first(title, fallback.title), artists.isEmpty() ? fallback.artists : artists,
                    first(album, fallback.album), first(albumId, fallback.albumId),
                    ownChannel || !otherChannel ? first(channel, fallback.channel) : fallback.channel,
                    first(channelId, fallback.channelId),
                    ownChannel ? verifiedChannel || channelId.equals(fallback.channelId) && fallback.verifiedChannel
                            : fallback.verifiedChannel, first(type, fallback.type),
                    durationMs > 0 ? durationMs : fallback.durationMs, musicCategory || fallback.musicCategory);
        }
    }

    record Native(@Nullable Recording track, List<Recording> counterparts) {
    }

    record Playback(boolean playable, @Nullable Recording metadata) {
    }

    interface Catalog {
        Native nativeInfo(String videoId) throws IOException, JSONException;
        List<Recording> search(Source source, String query, Direction direction) throws IOException, JSONException;
        Playback playback(String videoId, boolean source) throws IOException, JSONException;

        default Playback cachedPlayback(String videoId) throws IOException, JSONException {
            return playback(videoId, false);
        }

        default int verificationSlots() {
            return 4;
        }
    }

    private record Match(Recording recording, int tier, int evidence,
                         @Nullable SmartVideoCache.Mapping mapping) {
        Match(Recording recording, int tier, int evidence) {
            this(recording, tier, evidence, null);
        }
    }

    // Only strip recognised presentation labels, never arbitrary parenthetical lyrics or version names.
    private static final String MV = "(?:official\\s+(?:music\\s+)?video|(?:official\\s+)?m\\s*/?\\s*v"
            + "|music\\s+video|官方(?:音乐|音樂)?(?:录影带|錄影帶|视频|視頻|影片|mv)|뮤직\\s*비디오|ミュージックビデオ)";
    private static final String PRESENTATION = "(?:" + MV + "|official\\s+audio|lyric\\s+video|lyrics?"
            + "|visuali[sz]er|(?:official\\s+)?performance\\s+video|[高清]清(?:版)?|歌词版|歌詞版)";
    private static final Pattern MV_WORDS = Pattern.compile(
            "(?<![\\p{L}\\p{N}])" + MV + "(?![\\p{L}\\p{N}])|(?:官方.{0,3}(?:MV|[影视視]频))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DECORATION = Pattern.compile(
            "(?:\\s*[\\[(【]\\s*" + PRESENTATION + "\\s*[\\])】]|(?:\\s+[-|]\\s+|\\s+)" + PRESENTATION + "$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern FEATURE = Pattern.compile(
            "(?:\\s|[\\[(【])(?:feat\\.?|ft\\.?|featuring)\\s+([^\\])】]+)[\\])】]?$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern VERSION = Pattern.compile(
            "\\b(cover|remix(?:es)?|live|acoustic|instrumental|karaoke|nightcore|sped\\s*up|slowed|extended"
                    + "|radio\\s+edit|remaster(?:ed)?|demo|rework|version)\\b"
                    + "|翻唱|重混|混音|现场|現場|演唱会|演唱會|伴奏|纯音乐|純音樂|加速|减速|減速|慢速|加长|加長"
                    + "|カバー|ライブ|アコースティック|カラオケ|インスト|커버|라이브|어쿠스틱|가라오케"
                    + "|リミックス|리믹스|ريمكس|ريميكس|รีมิกซ์|ремикс|remistura"
                    + "|คัฟเวอร์|кавер|c[oó]ver|نسخة غنائية|trình diễn trực tiếp|прямой эфир|আনপ্লাগড"
                    + "|สด|حفلة مباشرة|مباشر|akustik|акустика|أكوستيك|อะคูสติก|nhạc không lời"
                    + "|инструментал|بدون غناء|บรรเลง|リマスター|리마스터|ремастер|إعادة الماستر|มาสเตอร์ใหม่"
                    + "|(?<![a-z0-9])dj(?![a-z0-9])|电音版|電音版|夜店版|ディージェイ版"
                    + "|氛围版|氛圍版|戏腔版|戲腔版"
                    + "|女生版|男生版|女声版|男声版|女聲版|男聲版",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NOT_MV = Pattern.compile(
            "\\b(?:lyrics?|visuali[sz]er|audio|performance)\\b|歌词|歌詞",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{M}\\p{N}]+");
    private static final Pattern TITLE_SEPARATOR = Pattern.compile("\\s+[-–—|:]\\s+");
    private static final Pattern GUEST_SEPARATOR = Pattern.compile("\\s*(?:,|、|&|＆|\\band\\b)\\s*");

    private static final String NOTE = "(?:viet\\s*sub|pinyin(?:\\s*lyrics)?|lyrics?(?:\\s+video)?|"
            + "lời\\s+(?:bài\\s+hát|nhạc)|phụ\\s*đề|(?:动[态態]|動[態态])?(?:mv\\s*)?歌[词詞]|字幕|拼音|"
            + "官方\\s*mv|(?:official\\s+)?(?:music\\s+video|m/v|mv)|official\\s+video)";
    private static final String NOTES = NOTE + "(?:\\s*[+&/|,·]\\s*" + NOTE + ")*";
    private static final Pattern TITLE_NOTE = Pattern.compile(
            "[\\[(【]\\s*" + NOTES + "\\s*[\\])】]");
    private static final Pattern TITLE_NOTE_EDGE = Pattern.compile(
            "^" + NOTES + "\\s*[:|：-]\\s*|(?:\\s+|[|/·—–]\\s*)" + NOTES + "$");
    private static final Pattern BILINGUAL_SEPARATOR = Pattern.compile("\\s*(?:\\|{1,2}|/|·)\\s*");
    private static final Pattern BILINGUAL_BRACKETS = Pattern.compile("(.+?)\\s*[\\[(【]([^\\[()\\]【】]+)[\\])】]$");
    private static final Pattern LANGUAGE_BOUNDARY = Pattern.compile("\\s*\\|{1,2}\\s*");
    private static final Pattern ARTIST_BOUNDARY = Pattern.compile("\\s+(?:-|–|—|:|by)\\s+|\\s*[:—]\\s*");
    private static final Pattern BOOK_TITLE_PAIR = Pattern.compile("(.+?)\\s*《([^《》]+)》|《([^《》]+)》\\s*(.+)");
    private static final Pattern LEADING_ARTIST = Pattern.compile("^[\\[(【]([^\\[()\\]【】]+)[\\])】]\\s*(.+)");
    private static final Pattern TITLE_GENRE = Pattern.compile("^【(?:中国风|中國風)】\\s*");
    private static final Pattern LEADING_NOTE = Pattern.compile(
            "^\\s*[\\[(【]\\s*" + NOTES + "\\s*[\\])】]\\s*");
    private static final Pattern TRAILING_MUSIC_MARKS = Pattern.compile("[♪♫♬]+$");
    private static final Pattern TRAILING_LYRIC_QUOTE = Pattern.compile(
            "\\s*(?:「[^「」]{1,120}」|『[^『』]{1,120}』|“[^“”]{1,120}”|\"[^\"]{1,120}\"|«[^«»]{1,120}»)$");
    private static final Pattern HAN = Pattern.compile("\\p{sc=Han}");
    private static final Pattern LATIN = Pattern.compile("\\p{sc=Latin}");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");

    private static final int MAX_IDS_PER_SOURCE = 12;
    private static final int MAX_PLAYBACK_CHECKS = 4;

    static final class RequestFailure extends IOException {
        final Status status;

        RequestFailure(Status status) {
            super(status.name());
            this.status = status;
        }
    }

    private final Catalog catalog;
    private final EnableAudioVideoSwitchPatch.Condition current;
    private final long operation;
    private final UnaryOperator<String> simplifyTitle;
    private final UnaryOperator<String> romanizeTitle;
    private final EnumSet<Status> failures = EnumSet.noneOf(Status.class);
    private int candidateChecks;
    private final Map<String, Playback> playbackResults = new LinkedHashMap<>();
    private int successfulSearches;
    @Nullable private Recording nativeSource;
    private final Map<String, String> discoveredBy = new LinkedHashMap<>();

    AudioVideoSearch(Catalog catalog, EnableAudioVideoSwitchPatch.Condition current) {
        this(catalog, current, 0);
    }

    AudioVideoSearch(Catalog catalog, EnableAudioVideoSwitchPatch.Condition current, long operation) {
        this(catalog, current, operation, CharactersConverter::toSimplified, AudioVideoSearch::readTitle);
    }

    AudioVideoSearch(Catalog catalog, EnableAudioVideoSwitchPatch.Condition current, long operation,
                     UnaryOperator<String> simplifyTitle, UnaryOperator<String> romanizeTitle) {
        this.catalog = catalog;
        this.current = current;
        this.operation = operation;
        this.simplifyTitle = simplifyTitle;
        this.romanizeTitle = romanizeTitle;
    }

    @Nullable
    SmartVideoCache.Mapping revalidateCache(Direction direction, List<SmartVideoCache.Mapping> rows,
                                            Consumer<SmartVideoCache.Mapping> invalidate) {
        if (rows.isEmpty()) return null;
        SmartVideoCache.Mapping pair = rows.get(0);
        String id = pair.target(direction);
        Playback answer = playback(id, false, true);
        // Transport failures, a denied request and partial metadata leave the mapping intact.
        if (answer == null || !answer.playable() || answer.metadata() == null) return null;
        Recording actual = answer.metadata();
        if (!id.equals(actual.id())) return null;
        if (pair.manual()) {
            if (!compatibleType(actual, direction)) return null;
            long recordedDuration = direction == Direction.AUDIO ? pair.audioMs() : pair.videoMs();
            return current.ok() && closeDuration(recordedDuration, actual.durationMs(), true) ? pair : null;
        }
        if (!isMusicType(actual.type())) return null;
        boolean wrongDirection = (direction == Direction.AUDIO) != AUDIO_TYPE.equals(actual.type());
        if (wrongDirection || hasConflictingArtistId(actual, pair.artistId())) {
            invalidate.accept(pair);
            return null;
        }
        Recording original = new Recording(id, pair.title(), List.of(new Artist(pair.artist(), pair.artistId())),
                "", "", "", "", false, "", pair.audioMs(), true);
        boolean title = titlesAgree(original, actual)
                || containsNamedTitlePair(pair.title(), pair.artist(), cleanDisplayTitle(actual.title()));
        if (!title || !versionsAgree(original, actual) || identities(actual).size() != 1
                || !hasDirectArtist(actual, new Artist(pair.artist(), pair.artistId()))) return null;
        boolean mv = "verified_player_mv".equals(pair.evidence())
                && (direction == Direction.AUDIO || officialMvSource(actual));
        return current.ok() && actual.durationMs() > 0 && (mv || closeDuration(
                direction == Direction.AUDIO ? pair.videoMs() : pair.audioMs(), actual.durationMs(), true)) ? pair : null;
    }

    private List<Recording> choices = List.of();
    @Nullable private Recording sourceRecording;
    private boolean interactive;
    @Nullable private String customQuery;
    private final Set<String> uncertainRows = new HashSet<>();
    private final Set<String> accessDenied = new HashSet<>();

    Result discover(String id, String type, long duration, Direction direction, @Nullable String cachedId,
                    @Nullable Recording local, @Nullable String query) {
        interactive = true;
        customQuery = query;
        return find(id, type, duration, direction, cachedId, local);
    }

    List<Recording> choices() {
        return choices;
    }

    Result confirmChoice(Recording candidate, Direction direction, Catalog verifier) {
        Recording source = sourceRecording;
        if (source == null || !current.ok() || !choices.contains(candidate)) return new Result(Status.CANCELLED, null);
        try {
            // The dialog can stay open while the session or availability changes.
            Playback answer = verifier.playback(candidate.id(), false);
            if (!current.ok()) return new Result(Status.CANCELLED, null);
            Recording actual = answer.metadata();
            if (!answer.playable() || actual == null || !candidate.id().equals(actual.id())
                    || !compatibleType(actual, direction) || !plausible(source, actual, direction)) {
                return new Result(Status.UNPLAYABLE, null);
            }
            String videoType = direction == Direction.VIDEO ? actual.type() : source.type();
            if (direction == Direction.VIDEO && videoType.isEmpty()) videoType = USER_MUSIC_TYPE;
            Artist artist = source.artists().isEmpty() ? new Artist("", "") : source.artists().get(0);
            boolean toVideo = direction == Direction.VIDEO;
            SmartVideoCache.Mapping pair = new SmartVideoCache.Mapping(
                    toVideo ? source.id() : actual.id(), toVideo ? actual.id() : source.id(), videoType,
                    source.title(), artist.name(), artist.channelId(),
                    toVideo ? source.durationMs() : actual.durationMs(),
                    toVideo ? actual.durationMs() : source.durationMs(),
                    discoveredBy.getOrDefault(candidate.id(), "USER"), "user_confirmed_player", true, null);
            return new Result(Status.FOUND, actual.id(), pair.valid() ? pair : null);
        } catch (IOException | JSONException ex) {
            recordFailure("manual PLAYER", ex);
            return new Result(ex instanceof RequestFailure failure ? failure.status : Status.NETWORK_ERROR, null);
        }
    }

    private static boolean compatibleType(Recording actual, Direction direction) {
        return direction == Direction.AUDIO ? AUDIO_TYPE.equals(actual.type())
                : !AUDIO_TYPE.equals(actual.type()) && (isMusicType(actual.type())
                        || actual.type().isEmpty() && actual.musicCategory());
    }

    private boolean plausible(Recording source, Recording candidate, Direction direction) {
        String type = candidate.type();
        if (isMusicType(type) && (direction == Direction.AUDIO) != AUDIO_TYPE.equals(type)) return false;
        if (!source.title().isEmpty() && !candidate.title().isEmpty()
                && !versionsAgree(source, candidate)) return false;
        return artistEvidence(source, candidate) != ArtistEvidence.CONFLICT
                || samePerformerName(source, candidate)
                || differentScripts(primaryArtist(source), primaryArtist(candidate));
    }

    private int discoveryScore(Recording source, Recording item, boolean nativeLink) {
        int score = nativeLink ? 28 : 0;
        if (titlesAgree(source, item)) score += 24;
        else if (titleHint(source, item)) score += 19;
        else {
            String title = key(cleanDisplayTitle(baseTitle(source)));
            String other = key(cleanDisplayTitle(baseTitle(item, source)));
            if (title.codePointCount(0, title.length()) >= 4
                    && (other.startsWith(title + " ") || other.endsWith(" " + title))) score += 9;
            else if (other.codePointCount(0, other.length()) >= 4
                    && (title.startsWith(other + " ") || title.endsWith(" " + other))) score += 7;
            else if (hasHan(title) && hasHan(other)) {
                String a = compactKey(simplifyTitle.apply(title));
                String b = compactKey(simplifyTitle.apply(other));
                String shortTitle = a.length() < b.length() ? a : b;
                String longTitle = a.length() < b.length() ? b : a;
                if (shortTitle.length() >= 4 && shortTitle.length() * 3 >= longTitle.length() * 2
                        && (longTitle.startsWith(shortTitle) || longTitle.endsWith(shortTitle))) score += 9;
            }
        }
        if (artistEvidence(source, item) == ArtistEvidence.LINKED) score += 13;
        else if (samePerformerName(source, item)) score += 8;
        if (closeDuration(source.durationMs(), item.durationMs(), true)) score += 4;
        if (officialMvSource(item)) score += 2;
        if (sameOwner(source, item)) score += 2;
        if (!source.albumId().isEmpty() && source.albumId().equals(item.albumId())) score += 2;
        return score;
    }

    Result find(String id, String type, long durationMs, Direction direction, @Nullable String cachedId) {
        return find(id, type, durationMs, direction, cachedId, null);
    }

    Result find(String id, String type, long durationMs, Direction direction, @Nullable String cachedId,
                @Nullable Recording local) {
        if (!current.ok()) return failure();
        Recording source = new Recording(id, "", List.of(), "", "", "", "", false, type, durationMs, true);
        if (local != null && id.equals(local.id())) source = source.withFallback(local);

        Native nativeInfo = null;
        EnableAudioVideoSwitchPatch.debug(operation, () -> "source NEXT start id=" + id);
        try {
            nativeInfo = catalog.nativeInfo(id);
            int links = nativeInfo.counterparts().size();
            EnableAudioVideoSwitchPatch.debug(operation, () -> "source NEXT completed counterparts=" + links);
            if (nativeInfo.track() != null && id.equals(nativeInfo.track().id())) {
                nativeSource = nativeInfo.track();
                source = enrichSource(source, nativeSource);
            }
        } catch (IOException | JSONException ex) {
            recordFailure("source NEXT", ex);
        }
        if (!current.ok()) return failure();
        if (!hasSearchMetadata(source)) {
            Playback details = playback(id, true);
            if (details != null && details.metadata() != null && id.equals(details.metadata().id())) {
                source = enrichSource(source, details.metadata());
            }
        }
        Recording initialSource = source;
        EnableAudioVideoSwitchPatch.debug(operation, () -> "source resolved " + describe(initialSource)
                + " localIdMatch=" + (local != null && id.equals(local.id())));

        Map<String, Recording> candidates = new LinkedHashMap<>();
        Set<String> nativeIds = new HashSet<>();
        Set<String> conflicts = new HashSet<>();
        Set<String> checked = new HashSet<>();
        if (nativeInfo != null && nativeInfo.track() != null && id.equals(nativeInfo.track().id())) {
            for (Recording counterpart : nativeInfo.counterparts()) {
                if (!eligibleId(id, counterpart.id()) || nativeIds.size() == 3) continue;
                candidates.putIfAbsent(counterpart.id(), counterpart);
                nativeIds.add(counterpart.id());
                discoveredBy.putIfAbsent(counterpart.id(), "NATIVE_NEXT");
            }
        }

        // Only one native candidate may use a verification slot before independent discovery.
        Match best = null;
        for (Match match : customQuery == null ? rank(source, direction, candidates, nativeIds) : List.<Match>of()) {
            if (match.tier() != 3) continue;
            checked.add(match.recording().id());
            best = verify(source, direction, match, true);
            if (best != null && best.tier() == 3) return found(best);
            break;
        }

        if (hasSearchMetadata(source) || customQuery != null || interactive && !source.title().isEmpty()) {
            String query = customQuery == null || customQuery.isEmpty() ? (baseTitle(source) + " " + primaryArtist(source)).trim() : customQuery;
            for (Source provider : Source.values()) {
                if (!current.ok()) return failure();
                EnableAudioVideoSwitchPatch.debug(operation, () -> provider + " discovery start");
                try {
                    List<Recording> rows = catalog.search(provider, query, direction);
                    successfulSearches++;
                    EnableAudioVideoSwitchPatch.debug(operation, () -> provider + " discovery candidates=" + rows.size());
                    int admitted = 0;
                    for (Recording candidate : rows) {
                        if (id.equals(candidate.id())) {
                            source = enrichSource(source, candidate);
                        } else if (eligibleId(id, candidate.id()) && admitted < MAX_IDS_PER_SOURCE) {
                            admitted++;
                            Recording previous = candidates.get(candidate.id());
                            if (previous != null && (contradicts(previous, candidate)
                                    || interactive && isMusicType(previous.type()) && isMusicType(candidate.type())
                                        && AUDIO_TYPE.equals(previous.type()) != AUDIO_TYPE.equals(candidate.type()))) {
                                if (interactive) {
                                    uncertainRows.add(candidate.id());
                                    if (plausible(source, candidate, direction) && (!plausible(source, previous, direction)
                                            || discoveryScore(source, candidate, false) > discoveryScore(source, previous, false))) {
                                        candidates.put(candidate.id(), candidate);
                                        discoveredBy.put(candidate.id(), provider.name());
                                    }
                                    continue;
                                }
                                boolean candidateExact = titlesAgree(source, candidate);
                                boolean previousExact = titlesAgree(source, previous);
                                if (versionsAgree(previous, candidate)
                                        && artistEvidence(previous, candidate) != ArtistEvidence.CONFLICT
                                        && (candidateExact && titleHint(source, previous)
                                            || previousExact && titleHint(source, candidate))) {
                                    // Keep the exact row without importing metadata from the alternate display title.
                                    if (candidateExact) {
                                        candidates.put(candidate.id(), candidate);
                                        discoveredBy.put(candidate.id(), provider.name());
                                    }
                                } else {
                                    conflicts.add(candidate.id());
                                    reject(candidate, "conflicting search rows");
                                }
                            } else {
                                candidates.merge(candidate.id(), candidate, AudioVideoSearch::mergeEvidence);
                                discoveredBy.putIfAbsent(candidate.id(), provider.name());
                            }
                        }
                    }
                } catch (IOException | JSONException ex) {
                    recordFailure(provider + " discovery", ex);
                }
            }
        } else {
            failures.add(Status.METADATA_MISSING);
        }

        // AutoSongVersion also supplies this cache. Reverify its IDs as candidates.
        if (eligibleId(id, cachedId)) {
            candidates.putIfAbsent(cachedId,
                    new Recording(cachedId, "", List.of(), "", "", "", "", false, "", 0, false));
        }
        for (String conflict : conflicts) candidates.remove(conflict);
        sourceRecording = source;
        List<Match> matches = rank(source, direction, candidates, nativeIds);
        boolean tied = false;
        int slots = Math.min(MAX_PLAYBACK_CHECKS, catalog.verificationSlots());
        for (Match match : matches) {
            if (!current.ok()) return failure();
            if (!checked.add(match.recording().id())) continue;
            if (!playbackResults.containsKey(match.recording().id()) && candidateChecks >= slots) {
                failures.add(Status.BUDGET_EXHAUSTED);
                continue;
            }
            if (customQuery == null) {
                Match verified = verify(source, direction, match, nativeIds.contains(match.recording().id()));
                if (verified != null && (!interactive || !uncertainRows.contains(match.recording().id()))) {
                    Match preferred = prefer(best, verified);
                    if (preferred != best) tied = false;
                    else if (best != null && best.tier() == verified.tier() && best.evidence() == verified.evidence()) tied = true;
                    best = preferred;
                }
            } else {
                playback(match.recording().id(), false);
            }
            if (!interactive && best != null && best.tier() == 3) break;
        }
        if (interactive && tied) best = null;
        if (interactive && best == null) {
            List<Recording> available = new ArrayList<>();
            for (Match match : matches) {
                Recording item = match.recording();
                Playback answer = playbackResults.get(item.id());
                if (accessDenied.contains(item.id())) continue;
                if (answer != null && (!answer.playable() || answer.metadata() == null
                        || !item.id().equals(answer.metadata().id()) || !compatibleType(answer.metadata(), direction)
                        || !plausible(source, answer.metadata(), direction))) continue;
                available.add(answer == null ? item : answer.metadata().withFallback(item));
                if (available.size() == 8) break;
            }
            choices = List.copyOf(available);
        }
        return best == null ? failure() : found(best);
    }

    private static boolean hasSearchMetadata(Recording item) {
        return !key(item.title()).isEmpty() && !identities(item).isEmpty();
    }

    private static Recording enrichSource(Recording source, Recording evidence) {
        if (contradicts(source, evidence)) return source;
        Recording merged = source.withFallback(evidence);
        if (source.artists().size() == 1 && source.artists().get(0).channelId().isEmpty()
                && !evidence.artists().isEmpty() && artistsAgree(source, evidence)) {
            // A matching structured credit can add IDs; a publisher never replaces the player credit.
            return new Recording(merged.id(), merged.title(), evidence.artists(), merged.album(), merged.albumId(),
                    merged.channel(), merged.channelId(), merged.verifiedChannel(), merged.type(),
                    merged.durationMs(), merged.musicCategory());
        }
        return merged;
    }

    @Nullable
    private Match verify(Recording source, Direction direction, Match match, boolean nativeLink) {
        Recording advertised = match.recording();
        Playback target = playback(advertised.id(), false);
        if (target == null) return null;
        Recording actual = target.metadata();
        if (!target.playable()) {
            failures.add(Status.UNPLAYABLE);
            return reject(advertised, "player denied playback");
        }
        if (actual == null || !advertised.id().equals(actual.id())) {
            failures.add(Status.METADATA_MISSING);
            return reject(advertised, "missing matching player metadata");
        }
        EnableAudioVideoSwitchPatch.debug(operation, () -> "player verified " + describe(actual));
        if (nativeLink && contradicts(source, actual)) {
            return reject(actual, "native counterpart conflicts with current recording");
        }
        boolean hinted = !nativeLink && !titlesAgree(source, advertised) && titleHint(source, advertised);
        // A decorated PLAYER title needs both a complete title/artist pair and independent credits
        // from PLAYER itself. Search credits and transliteration alone cannot confirm it.
        boolean playerNamedPair = displayHasNamedPair(baseTitle(source, actual), primaryArtist(source),
                cleanDisplayTitle(actual.title()));
        boolean corroboratedArtist = playerNamedPair && actual.artists().isEmpty()
                && samePerformerName(source, advertised) && !advertised.artists().isEmpty();
        boolean verifiedPair = playerNamedPair && (corroboratedArtist
                || artistEvidence(source, actual) == ArtistEvidence.LINKED);
        if (hinted && (!(titlesAgree(source, actual) || verifiedPair) || !versionsAgree(source, actual))) {
            return reject(actual, "player did not confirm the original title and version");
        }
        if (contradicts(advertised, actual) && (!hinted || !versionsAgree(advertised, actual)
                || artistEvidence(advertised, actual) == ArtistEvidence.CONFLICT)) {
            return reject(advertised, "search/player metadata conflict");
        }
        if (direction == Direction.AUDIO && !AUDIO_TYPE.equals(actual.type())
                || direction == Direction.VIDEO && AUDIO_TYPE.equals(actual.type())) {
            return reject(advertised, "player type does not confirm requested direction");
        }
        if (!nativeLink && !isMusicType(advertised.type()) && !isMusicType(actual.type()) && !actual.musicCategory()) {
            return reject(advertised, "player did not identify music");
        }
        Recording confirmed = actual.withFallback(advertised);
        String title = !hinted && MV_WORDS.matcher(fold(advertised.title())).find()
                ? advertised.title() : confirmed.title();
        Recording finalRecording = new Recording(confirmed.id(), title, confirmed.artists(),
                confirmed.album(), confirmed.albumId(), confirmed.channel(), confirmed.channelId(),
                confirmed.verifiedChannel(), confirmed.type(), actual.durationMs(), confirmed.musicCategory());
        Assessment result = classify(source, finalRecording, direction, nativeLink, true, verifiedPair, corroboratedArtist);
        logCandidate(finalRecording, "player", result);
        Match matchResult = result.match();
        if (matchResult == null) return null;
        return new Match(matchResult.recording(), matchResult.tier(), matchResult.evidence(),
                evidenceFor(source, actual, direction));
    }

    @Nullable
    private SmartVideoCache.Mapping evidenceFor(Recording source, Recording actual, Direction direction) {
        Recording authority = nativeSource;
        if (authority == null || !authority.id().equals(source.id()) || authority.artists().isEmpty()
                || source.durationMs() <= 0 || actual.durationMs() <= 0 || !isMusicType(actual.type())
                || !isMusicType(source.type()) || !versionTags(authority).isEmpty() || !versionTags(actual).isEmpty()
                || !versionTags(source).isEmpty()) return null;
        if (identities(authority).size() != 1 || identities(actual).size() != 1
                || artistEvidence(authority, actual) == ArtistEvidence.CONFLICT) return null;
        if (isMusicType(authority.type()) && AUDIO_TYPE.equals(authority.type()) != AUDIO_TYPE.equals(source.type())) {
            return null;
        }
        Artist artist = authority.artists().get(0);
        // Only structured NEXT credits for the source and PLAYER for the target create durable evidence.
        // An exact shared publisher or a search-only artist alias is insufficient.
        String title = baseTitle(authority, actual);
        if (!hasDirectArtist(actual, artist) || contradicts(source, authority)
                || !(titlesAgree(authority, actual)
                    || containsNamedTitlePair(title, artist.name(), cleanDisplayTitle(actual.title())))) return null;

        boolean toVideo = direction == Direction.VIDEO;
        Recording video = toVideo ? actual : source;
        boolean mv = officialMvSource(video);
        if (!mv && !closeDuration(source.durationMs(), actual.durationMs(), true)) return null;
        String provider = discoveredBy.get(actual.id());
        SmartVideoCache.Mapping pair = new SmartVideoCache.Mapping(
                toVideo ? source.id() : actual.id(), toVideo ? actual.id() : source.id(), video.type(),
                title, artist.name(), artist.channelId(), toVideo ? source.durationMs() : actual.durationMs(),
                toVideo ? actual.durationMs() : source.durationMs(),
                provider == null ? "RAM_PLAYER" : provider,
                mv ? "verified_player_mv" : "verified_player_ordinary", false, null);
        return pair.valid() ? pair : null;
    }

    private static boolean hasConflictingArtistId(Recording actual, String artistId) {
        return !actual.artists().isEmpty() && !actual.artists().get(0).channelId().isEmpty()
                && !artistId.equals(actual.artists().get(0).channelId());
    }

    private static boolean hasDirectArtist(Recording actual, Artist expected) {
        if (expected.channelId().isEmpty()) return false;
        if (!actual.artists().isEmpty()) return haveSameId(actual.artists().get(0), expected);
        return expected.channelId().equals(actual.channelId())
                && !artistKey(expected.name()).isEmpty()
                && artistKey(expected.name()).equals(artistKey(actual.channel()));
    }

    @Nullable
    private Playback playback(String id, boolean source) {
        return playback(id, source, false);
    }

    @Nullable
    private Playback playback(String id, boolean source, boolean cache) {
        if (!current.ok()) return null;
        if (playbackResults.containsKey(id)) return playbackResults.get(id);
        if (!source) {
            if (candidateChecks == MAX_PLAYBACK_CHECKS) {
                failures.add(Status.BUDGET_EXHAUSTED);
                return null;
            }
            candidateChecks++;
        }
        EnableAudioVideoSwitchPatch.debug(operation, () -> (source ? "source" : "candidate") + " PLAYER start id=" + id);
        try {
            Playback answer = cache ? catalog.cachedPlayback(id) : catalog.playback(id, source);
            playbackResults.put(id, answer);
            return answer;
        } catch (IOException | JSONException ex) {
            playbackResults.put(id, null);
            if (ex instanceof RequestFailure failure && (failure.status == Status.AUTH_REQUIRED
                    || failure.status == Status.UNPLAYABLE)) accessDenied.add(id);
            recordFailure(cache ? "cache PLAYER" : source ? "source PLAYER" : "candidate PLAYER", ex);
        }
        return null;
    }

    private void recordFailure(String stage, Exception ex) {
        Status status = ex instanceof RequestFailure failure ? failure.status
                : ex instanceof SocketTimeoutException ? Status.TIMEOUT
                : ex instanceof JSONException ? Status.SCHEMA_ERROR : Status.NETWORK_ERROR;
        failures.add(status);
        EnableAudioVideoSwitchPatch.debug(operation, () -> stage + " ended status=" + status
                + " exception=" + ex.getClass().getSimpleName());
    }

    @Nullable
    private Match reject(Recording item, String reason) {
        EnableAudioVideoSwitchPatch.debug(operation, () -> "candidate " + describe(item) + " rejected: " + reason);
        return null;
    }

    private Result failure() {
        if (!current.ok()) return new Result(Status.CANCELLED, null);
        for (Status status : List.of(Status.AUTH_REQUIRED, Status.CLIENT_ERROR, Status.UNPLAYABLE, Status.BUDGET_EXHAUSTED)) {
            if (failures.contains(status)) return new Result(status, null);
        }
        if (successfulSearches > 0) {
            return new Result(!failures.isEmpty() ? Status.PARTIAL_NO_MATCH : Status.NO_MATCH, null);
        }
        for (Status status : List.of(Status.METADATA_MISSING, Status.TIMEOUT, Status.HTTP_ERROR, Status.RESPONSE_TOO_LARGE,
                Status.INVALID_JSON, Status.SCHEMA_ERROR, Status.NETWORK_ERROR)) {
            if (failures.contains(status)) return new Result(status, null);
        }
        return new Result(Status.NO_MATCH, null);
    }

    private Result found(Match match) {
        if (!current.ok()) return failure();
        return new Result(Status.FOUND, match.recording().id(), match.mapping());
    }

    private List<Match> rank(Recording source, Direction direction, Map<String, Recording> candidates,
                             Set<String> nativeIds) {
        List<Match> matches = new ArrayList<>();
        for (Recording candidate : candidates.values()) {
            boolean nativeLink = nativeIds.contains(candidate.id());
            if (interactive && !nativeLink) {
                if (!plausible(source, candidate, direction)) continue;
                int score = discoveryScore(source, candidate, false);
                if (score == 0 && customQuery == null && !candidate.title().isEmpty()
                        && !source.title().isEmpty() && !candidate.artists().isEmpty()) continue;
                matches.add(new Match(candidate, 0, score));
                continue;
            }
            Assessment result = classify(source, candidate, direction, nativeIds.contains(candidate.id()), false, false, false);
            logCandidate(candidate, "search", result);
            if (result.match() != null) matches.add(result.match());
        }
        matches.sort(Comparator.comparingInt(Match::tier).thenComparingInt(Match::evidence).reversed());
        return matches;
    }

    private void logCandidate(Recording item, String stage, Assessment assessment) {
        EnableAudioVideoSwitchPatch.debug(operation, () -> "candidate " + stage + " " + describe(item)
                + " artistLink=" + assessment.artist()
                + (assessment.match() == null ? " rejected=" : " state=") + assessment.reason());
    }

    @Nullable
    private static Match prefer(@Nullable Match left, @Nullable Match right) {
        if (right == null) return left;
        return left == null || right.tier() > left.tier()
                || right.tier() == left.tier() && right.evidence() > left.evidence() ? right : left;
    }

    private enum ArtistEvidence { LINKED, UNCERTAIN, CONFLICT }

    private record Assessment(@Nullable Match match, String reason, ArtistEvidence artist) {
    }

    private Assessment classify(Recording source, Recording candidate, Direction direction,
                                       boolean nativeLink, boolean confirmed, boolean verifiedPair, boolean corroboratedArtist) {
        String type = candidate.type();
        ArtistEvidence artist = artistEvidence(source, candidate);
        if (!type.isEmpty() && !isMusicType(type)
                || direction == Direction.VIDEO && AUDIO_TYPE.equals(type)
                || direction == Direction.AUDIO && !type.isEmpty() && !AUDIO_TYPE.equals(type)) {
            return new Assessment(null, "incompatible media type", artist);
        }

        boolean bothTitles = !source.title().isEmpty() && !candidate.title().isEmpty();
        boolean title = bothTitles && (verifiedPair || titlesAgree(source, candidate));
        if (bothTitles && !versionsAgree(source, candidate)) {
            return new Assessment(null, "recording version differs", artist);
        }
        boolean hinted = bothTitles && !title && !confirmed && !nativeLink && titleHint(source, candidate);
        if (bothTitles && !title && !hinted) {
            return new Assessment(null, "title differs", artist);
        }
        if (corroboratedArtist) artist = ArtistEvidence.LINKED;
        if (!confirmed && artist == ArtistEvidence.CONFLICT && samePerformerName(source, candidate)) {
            artist = ArtistEvidence.UNCERTAIN;
        }
        if (artist == ArtistEvidence.CONFLICT) {
            return new Assessment(null, "structured artist credits differ", artist);
        }
        if (confirmed && !nativeLink && (!title || artist != ArtistEvidence.LINKED)) {
            return new Assessment(null, !title ? "title not confirmed" : "artist link not confirmed", artist);
        }

        boolean bothAlbumIds = !source.albumId().isEmpty() && !candidate.albumId().isEmpty();
        boolean sameAlbum = bothAlbumIds ? source.albumId().equals(candidate.albumId())
                : !key(source.album()).isEmpty() && key(source.album()).equals(key(candidate.album()));
        if (confirmed && !nativeLink && hasVersionQualifier(source) && !sameAlbum) {
            return new Assessment(null, "album not confirmed for this version", artist);
        }
        boolean linked = artist == ArtistEvidence.LINKED;
        boolean official = nativeLink || linked && (sameOwner(source, candidate)
                || candidate.verifiedChannel() || VIDEO_TYPE.equals(type) || AUDIO_TYPE.equals(type)
                || OFFICIAL_MUSIC_TYPE.equals(type));
        boolean comparableLength = closeDuration(source.durationMs(), candidate.durationMs(), confirmed);
        boolean knownLength = source.durationMs() > 0 && candidate.durationMs() > 0;
        int evidence = (nativeLink ? 16 : 0) + (linked ? 8 : 0) + (title ? 4 : 0)
                + (hinted ? 2 : 0) + (sameAlbum ? 2 : 0) + (knownLength && comparableLength ? 1 : 0);
        int tier;
        if (direction == Direction.AUDIO) {
            if (!nativeLink && !officialMvSource(source) && !comparableLength) {
                return new Assessment(null, "audio duration outside tolerance", artist);
            }
            if (confirmed && (!official || !AUDIO_TYPE.equals(type))) {
                return new Assessment(null, "official audio type not confirmed", artist);
            }
            tier = official && AUDIO_TYPE.equals(type) ? (nativeLink || sameAlbum ? 3 : 2) : 0;
        } else {
            boolean mvSignal = (VIDEO_TYPE.equals(type) || MV_WORDS.matcher(fold(candidate.title())).find())
                    && !NOT_MV.matcher(fold(candidate.title())).find();
            boolean officialMv = official && mvSignal;
            if (confirmed && !officialMv && !comparableLength) {
                return new Assessment(null, "video duration missing or differs by over 5000 ms", artist);
            }
            if (confirmed && !officialMv && !isMusicType(type) && !candidate.musicCategory()) {
                return new Assessment(null, "music category not confirmed", artist);
            }
            tier = officialMv ? 3 : !comparableLength || !linked ? 0 : official ? 2 : 1;
            if (!confirmed && mvSignal && title) evidence += 2;
        }

        // Unknown search metadata may become usable after PLAYER. A video with neither a title
        // match nor an artist link must not get the same priority as a well-described search row.
        if (hinted || !confirmed && !nativeLink && !title && !linked) tier = 0;
        String reason = confirmed ? "verified" : hinted ? "alternate title needs player evidence"
                : tier == 0 ? "needs player evidence" : "ranked";
        return new Assessment(new Match(candidate, tier, evidence), reason, artist);
    }

    private static boolean contradicts(Recording left, Recording right) {
        if (!left.title().isEmpty() && !right.title().isEmpty()
                && (!titlesAgree(left, right) || !versionsAgree(left, right))) return true;
        return artistEvidence(left, right) == ArtistEvidence.CONFLICT;
    }

    private boolean samePerformerName(Recording source, Recording candidate) {
        if (source.artists().size() != 1 || candidate.artists().size() != 1) return false;
        String name = artistKey(simplifyTitle.apply(source.artists().get(0).name()));
        String other = artistKey(simplifyTitle.apply(candidate.artists().get(0).name()));
        if (name.isEmpty() || other.isEmpty()) return false;
        if (name.equals(other)) return true;
        String reading = romanizeTitle.apply(name);
        String otherReading = romanizeTitle.apply(other);
        return reading != null && otherReading != null && !compactLatin(reading).isEmpty()
                && compactLatin(reading).equals(compactLatin(otherReading));
    }

    private static boolean sameOwner(Recording left, Recording right) {
        return !left.channelId().isEmpty() && left.channelId().equals(right.channelId());
    }

    private static ArtistEvidence artistEvidence(Recording left, Recording right) {
        Artist a = left.artists().isEmpty() ? null : left.artists().get(0);
        Artist b = right.artists().isEmpty() ? null : right.artists().get(0);
        if (a != null && b != null && !artistsAgree(left, right)) return ArtistEvidence.CONFLICT;
        if (a != null && b != null && haveSameId(a, b)) return ArtistEvidence.LINKED;

        // Uploaders are not performer credits. A publisher name or badge cannot overrule artist IDs.
        if (a != null && !a.channelId().isEmpty() && a.channelId().equals(right.channelId())
                || b != null && !b.channelId().isEmpty() && b.channelId().equals(left.channelId())) {
            return ArtistEvidence.LINKED;
        }
        return sameOwner(left, right) && artistsAgree(left, right)
                ? ArtistEvidence.LINKED : ArtistEvidence.UNCERTAIN;
    }

    private static String describe(Recording item) {
        return "id=" + item.id() + " title=" + safeLogText(item.title())
                + " artist=" + safeLogText(primaryArtist(item))
                + " credits=" + (!item.artists().isEmpty() ? "structured"
                        : item.channel().isEmpty() ? "missing" : "display-only")
                + " durationMs=" + item.durationMs()
                + " type=" + safeLogText(item.type());
    }

    private static String safeLogText(String value) {
        String safe = value.replaceAll("[\\p{Cntrl}]", " ")
                .replaceAll("(?i)https?://\\S+|(?:bearer|basic)\\s+\\S+|"
                        + "(?:cookie|authorization)\\s*[:=].*|"
                        + "(?:token|key|sid)\\s*[:=]\\s*\\S+", "[redacted]")
                .replaceAll("AIza[0-9A-Za-z_-]{35}|(?:gh[pousr]_|github_pat_)[A-Za-z0-9_]{20,}"
                        + "|eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+", "[redacted]");
        return safe.substring(0, Math.min(safe.length(), 120));
    }

    private static boolean officialMvSource(Recording source) {
        return !NOT_MV.matcher(fold(source.title())).find() &&
                (VIDEO_TYPE.equals(source.type()) || MV_WORDS.matcher(fold(source.title())).find()
                        && (source.verifiedChannel()
                            || OFFICIAL_MUSIC_TYPE.equals(source.type()) && !source.artists().isEmpty()));
    }

    static boolean isMusicType(String type) {
        return AUDIO_TYPE.equals(type) || VIDEO_TYPE.equals(type) || OFFICIAL_MUSIC_TYPE.equals(type)
                || USER_MUSIC_TYPE.equals(type);
    }

    private static boolean eligibleId(String source, @Nullable String candidate) {
        return !source.equals(candidate) && VideoInformation.isVideoId(candidate);
    }

    private static boolean closeDuration(long source, long candidate, boolean confirmed) {
        if (confirmed) return source > 0 && candidate > 0 && Math.abs(source - candidate) <= 5_000;
        // Search rows are often rounded to seconds or omit duration. The playback response
        // must still pass the strict test before a regular video can enter the queue.
        return source <= 0 || candidate <= 0 || Math.abs(source - candidate) <= 6_000;
    }

    private static boolean titlesAgree(Recording left, Recording right) {
        String a = key(baseTitle(left, right));
        String b = key(baseTitle(right, left));
        if (a.isEmpty() || b.isEmpty()) return false;
        // Accept punctuation/spacing differences, including scripts that do not separate words.
        return a.equals(b) || a.replace(" ", "").equals(b.replace(" ", ""));
    }

    /** These aliases only admit a candidate for verification. They are never part of titlesAgree. */
    private boolean titleHint(Recording source, Recording candidate) {
        String reference = baseTitle(source, candidate);
        String raw = baseTitle(candidate, source);
        if (reference.length() > 160 || raw.length() > 240 || key(reference).isEmpty()) return false;

        String cleaned = cleanDisplayTitle(raw);
        if (displayHasNamedPair(reference, primaryArtist(source), cleanDisplayTitle(candidate.title()))) return true;

        List<String> variants = new ArrayList<>();
        variants.add(cleaned);
        String withoutQuote = TRAILING_LYRIC_QUOTE.matcher(cleaned).replaceFirst("").trim();
        if (!withoutQuote.equals(cleaned)) {
            // An isolated lyric quote is a discovery hint only when the catalog already links the artist.
            if (artistEvidence(source, candidate) == ArtistEvidence.LINKED) variants.add(withoutQuote);
        }
        String[] bilingual = BILINGUAL_SEPARATOR.split(cleaned, 3);
        if (bilingual.length == 2 && differentScripts(bilingual[0], bilingual[1])) {
            variants.add(bilingual[0]);
            variants.add(bilingual[1]);
        }
        Matcher bracketed = BILINGUAL_BRACKETS.matcher(cleaned);
        if (bracketed.matches() && differentScripts(bracketed.group(1), bracketed.group(2))) {
            variants.add(bracketed.group(1));
            variants.add(bracketed.group(2));
        }

        boolean hanReference = hasHan(reference);
        String referenceKey = compactKey(reference);
        String reading = null;
        boolean readReference = false;
        for (String variant : variants) {
            String comparable = compactKey(variant);
            if (comparable.isEmpty()) continue;
            if (referenceKey.equals(comparable) || compactLatin(reference).equals(compactLatin(variant))) return true;
            if (hanReference && hasHan(variant)
                    && compactKey(simplifyTitle.apply(reference)).equals(compactKey(simplifyTitle.apply(variant)))) {
                return true;
            }
            if (!readReference) {
                reading = romanizeTitle.apply(reference);
                readReference = true;
            }
            String otherReading = romanizeTitle.apply(variant);
            if (reading != null && otherReading != null && !compactLatin(reading).isEmpty()
                    && compactLatin(reading).equals(compactLatin(otherReading))) return true;
            if (reading != null && LATIN.matcher(variant).find()
                    && !compactLatin(reading).isEmpty() && compactLatin(reading).equals(compactLatin(variant))) return true;
            if (otherReading != null && LATIN.matcher(reference).find()
                    && !compactLatin(otherReading).isEmpty() && compactLatin(otherReading).equals(compactLatin(reference))) {
                return true;
            }
        }
        return false;
    }

    private static String cleanDisplayTitle(String title) {
        String display = TRAILING_MUSIC_MARKS.matcher(fold(title).trim()).replaceFirst("").trim();
        display = TITLE_GENRE.matcher(display).replaceFirst("").trim();
        display = LEADING_NOTE.matcher(display).replaceFirst("").trim();
        display = TITLE_NOTE.matcher(display).replaceAll(" ").trim();
        return TITLE_NOTE_EDGE.matcher(display).replaceAll("").trim();
    }

    private boolean displayHasNamedPair(String reference, String artist, String display) {
        if (containsNamedTitlePair(reference, artist, display)) return true;
        String withoutQuote = TRAILING_LYRIC_QUOTE.matcher(display).replaceFirst("").trim();
        return !withoutQuote.equals(display) && containsNamedTitlePair(reference, artist, withoutQuote);
    }

    private boolean containsNamedTitlePair(String reference, String artist, String display) {
        if (namedTitlePair(reference, artist, display)) return true;
        String[] sections = LANGUAGE_BOUNDARY.split(display, 3);
        if (sections.length != 2 || hasHan(sections[0]) == hasHan(sections[1])) return false;
        boolean hanFirst = hasHan(sections[0]);
        String translation = hanFirst ? sections[1] : sections[0];
        return LATIN.matcher(translation).find()
                && namedTitlePair(reference, artist, hanFirst ? sections[0] : sections[1]);
    }

    private boolean namedTitlePair(String reference, String artist, String display) {
        if (reference.length() > 160 || artist.length() > 160 || display.length() > 240) return false;
        String name = compactKey(simplifyTitle.apply(artist));
        String title = compactKey(simplifyTitle.apply(reference));
        if (name.isEmpty() || title.isEmpty()) return false;
        String[] parts = ARTIST_BOUNDARY.split(display, 3);
        if (parts.length != 2) {
            Matcher book = BOOK_TITLE_PAIR.matcher(display);
            if (book.matches()) {
                parts = book.group(1) == null ? new String[] {book.group(3), book.group(4)}
                        : new String[] {book.group(1), book.group(2)};
            } else {
                Matcher bracketed = BILINGUAL_BRACKETS.matcher(display);
                if (!bracketed.matches()) {
                    bracketed = LEADING_ARTIST.matcher(display);
                    if (!bracketed.matches()) return false;
                }
                parts = new String[] {bracketed.group(1), bracketed.group(2)};
            }
        }
        String first = compactKey(simplifyTitle.apply(parts[0]));
        String second = compactKey(simplifyTitle.apply(parts[1]));
        return name.equals(first) && title.equals(second) || title.equals(first) && name.equals(second);
    }

    private static boolean differentScripts(String first, String second) {
        Character.UnicodeScript left = primaryScript(first);
        Character.UnicodeScript right = primaryScript(second);
        return left != null && right != null && left != right;
    }

    @Nullable
    private static Character.UnicodeScript primaryScript(String value) {
        return value.codePoints().filter(Character::isLetter)
                .mapToObj(Character.UnicodeScript::of)
                .filter(script -> script != Character.UnicodeScript.COMMON).findFirst().orElse(null);
    }

    private static boolean hasHan(String text) {
        return HAN.matcher(text).find();
    }

    private static String compactKey(String text) {
        return key(text).replace(" ", "");
    }

    private static String compactLatin(String text) {
        return compactKey(DIACRITICS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll(""));
    }

    @Nullable
    private static String readTitle(String text) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? TitleReading.read(text) : null;
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static final class TitleReading {
        @Nullable private static final Transliterator READER = create();

        @Nullable
        private static Transliterator create() {
            try {
                return Transliterator.getInstance("Any-Latin");
            } catch (RuntimeException ex) {
                return null;
            }
        }

        @Nullable
        static synchronized String read(String text) {
            return READER == null ? null : READER.transliterate(text);
        }
    }

    private static boolean versionsAgree(Recording source, Recording candidate) {
        return versionTags(source).equals(versionTags(candidate));
    }

    private static Set<String> versionTags(Recording item) {
        Set<String> versions = new HashSet<>();
        Matcher matches = VERSION.matcher(fold(baseTitle(item)));
        while (matches.find()) versions.add(switch (key(matches.group())) {
            case "remixes", "重混", "混音", "リミックス", "리믹스", "ريمكس", "ريميكس", "รีมิกซ์", "ремикс", "remistura" -> "remix";
            case "翻唱", "カバー", "커버", "คัฟเวอร์", "кавер", "cóver", "نسخة غنائية" -> "cover";
            case "现场", "現場", "演唱会", "演唱會", "ライブ", "라이브", "สด", "حفلة مباشرة",
                    "مباشر", "trình diễn trực tiếp", "прямой эфир" -> "live";
            case "アコースティック", "어쿠스틱", "akustik", "акустика", "أكوستيك", "อะคูสติก", "আনপ্লাগড" -> "acoustic";
            case "伴奏", "纯音乐", "純音樂", "インスト", "nhạc không lời", "инструментал", "بدون غناء", "บรรเลง" -> "instrumental";
            case "氛圍版" -> "氛围版";
            case "戲腔版" -> "戏腔版";
            case "电音版", "電音版", "夜店版", "ディージェイ版" -> "dj";
            case "カラオケ", "가라오케" -> "karaoke";
            case "remastered", "リマスター", "리마스터", "ремастер", "إعادة الماستر", "มาสเตอร์ใหม่" -> "remaster";
            default -> key(matches.group());
        });
        return versions;
    }

    private static boolean hasVersionQualifier(Recording item) {
        String title = baseTitle(item);
        Matcher matches = VERSION.matcher(title);
        while (matches.find()) {
            int end = matches.end();
            if (matches.start() > 0 && (end == title.length()
                    || title.indexOf(')', end) >= 0 || title.indexOf(']', end) >= 0
                    || title.indexOf('】', end) >= 0)) return true;
        }
        return false;
    }

    private static String baseTitle(Recording item) {
        return baseTitle(item, item);
    }

    private static String baseTitle(Recording item, Recording reference) {
        String title = DECORATION.matcher(fold(item.title())).replaceAll("").trim();
        title = FEATURE.matcher(title).replaceFirst("").trim();
        String[] parts = TITLE_SEPARATOR.split(title, 2);
        if (parts.length == 2 && isArtistPrefix(parts[0], item, reference)) {
            return parts[1].trim();
        }
        return title;
    }

    private static boolean isArtistPrefix(String prefix, Recording item, Recording reference) {
        String name = artistKey(prefix);
        return !name.isEmpty() && (identities(item).stream().anyMatch(a -> name.equals(artistKey(a.name())))
                || item != reference && identities(reference).stream().anyMatch(a -> name.equals(artistKey(a.name()))));
    }

    private static String primaryArtist(Recording item) {
        List<Artist> artists = identities(item);
        return artists.isEmpty() ? "" : artists.get(0).name()
                .replaceFirst("(?iu)\\s*(?:-\\s*Topic|VEVO)\\s*$", "").trim();
    }

    private static List<Artist> identities(Recording item) {
        List<Artist> result = new ArrayList<>(item.artists());
        if (result.isEmpty() && !artistKey(item.channel()).isEmpty()) {
            // A display channel (including Topic and VEVO) is not a canonical artist ID.
            result.add(new Artist(item.channel(), ""));
        }
        Matcher feature = FEATURE.matcher(DECORATION.matcher(fold(item.title())).replaceAll("").trim());
        if (feature.find()) {
            for (String guest : GUEST_SEPARATOR.split(feature.group(1))) {
                String normalized = artistKey(guest);
                if (!normalized.isEmpty() && result.stream().noneMatch(a -> artistKey(a.name()).equals(normalized))) {
                    result.add(new Artist(guest, ""));
                }
            }
        }
        return result;
    }

    private static boolean artistsAgree(Recording left, Recording right) {
        List<Artist> a = identities(left);
        List<Artist> b = identities(right);
        if (a.isEmpty() || b.isEmpty() || !sameArtist(a.get(0), b.get(0))) return false;
        // Player often omits guest credits altogether. Compare the full list when both supply it.
        if (left.artists().isEmpty() && a.size() == 1 || right.artists().isEmpty() && b.size() == 1) return true;
        if (a.size() != b.size()) return false;
        Set<Integer> matched = new HashSet<>();
        for (Artist guest : a.subList(1, a.size())) {
            boolean found = false;
            for (int i = 1; i < b.size(); i++) {
                if (!matched.contains(i) && sameArtist(guest, b.get(i))) {
                    matched.add(i);
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    private static boolean sameArtist(Artist left, Artist right) {
        if (haveSameId(left, right)) return true;
        if (!left.channelId().isEmpty() && !right.channelId().isEmpty()) return false;
        String name = artistKey(left.name());
        return !name.isEmpty() && name.equals(artistKey(right.name()));
    }

    private static boolean haveSameId(Artist left, Artist right) {
        return !left.channelId().trim().isEmpty() && left.channelId().equals(right.channelId());
    }

    private static Recording mergeEvidence(Recording first, Recording second) {
        if (first.artists().isEmpty() && !second.artists().isEmpty()) return second.withFallback(first);
        return first.withFallback(second);
    }

    private static String artistKey(String artist) {
        return key(fold(artist).replaceFirst("(?iu)\\s*(?:-\\s*Topic|VEVO)\\s*$", ""));
    }

    private static String fold(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private static String key(String text) {
        return NON_WORD.matcher(fold(text)).replaceAll(" ").trim();
    }

    private static String first(String left, String right) {
        return left.trim().isEmpty() ? right : left;
    }
}
