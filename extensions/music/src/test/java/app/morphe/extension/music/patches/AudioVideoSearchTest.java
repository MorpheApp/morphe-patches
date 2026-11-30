/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static app.morphe.extension.music.patches.AudioVideoSearch.*;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.AUDIO_TYPE;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.OFFICIAL_MUSIC_TYPE;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.USER_MUSIC_TYPE;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.VIDEO_TYPE;
import static org.junit.Assert.*;

public class AudioVideoSearchTest {
    private static final String AUDIO = "AAAAAAAAAAA";
    private static final String FIRST = "BBBBBBBBBBB";
    private static final String SECOND = "CCCCCCCCCCC";
    private static final String THIRD = "DDDDDDDDDDD";

    @Test
    public void officialMvWithoutOmvOutranksMorpheAndAllowsLongerIntro() {
        Recording audio = new Recording(AUDIO, "勇气", List.of(new Artist("棉子", "artist-棉子")),
                "", "", "棉子 - Topic", "upload-channel", false, AUDIO_TYPE, 200_000, true);
        TestCatalog catalog = new TestCatalog(audio);
        catalog.add(Source.MORPHE, row(FIRST, "勇气", "棉子", OFFICIAL_MUSIC_TYPE, 202_000));
        Recording mv = new Recording(SECOND, "棉子 - 勇气【官方MV】", List.of(), "", "", "棉子",
                "upload-channel", true, "", 260_000, false);
        catalog.add(Source.YOUTUBE, mv);
        catalog.playback.put(SECOND, new Playback(true, actual(mv, 260_000, USER_MUSIC_TYPE)));
        assertEquals(SECOND, search(catalog, Direction.VIDEO).videoId());
        assertEquals(List.of(Source.MORPHE, Source.MUSIC, Source.YOUTUBE), catalog.sources);
        assertEquals(List.of(SECOND), catalog.checked);
    }

    @Test
    public void regularVideoAcceptsExactlyFiveSecondsAndRejectsOneMillisecondMoreOrUnknown() {
        for (long duration : new long[] {205_000, 205_001, 0}) {
            Recording source = row(AUDIO, "多情种", "司夏", AUDIO_TYPE, 200_000);
            TestCatalog catalog = new TestCatalog(source);
            Recording clip = row(FIRST, "多情种", "司夏", OFFICIAL_MUSIC_TYPE, 206_000);
            catalog.add(Source.MUSIC, clip);
            catalog.playback.put(FIRST, new Playback(true, actual(clip, duration, OFFICIAL_MUSIC_TYPE)));
            Result result = search(catalog, Direction.VIDEO);
            assertEquals(duration == 205_000 ? FIRST : null, result.videoId());
        }
    }

    @Test
    public void wrongArtistDifferentVersionsAndMissingCreditsAreExcluded() {
        Recording audio = row(AUDIO, "下辈子还要和你成个家", "彤大王", AUDIO_TYPE, 200_000);
        TestCatalog catalog = new TestCatalog(audio);
        catalog.add(Source.MORPHE, row(FIRST, audio.title(), "其他歌手", VIDEO_TYPE, 200_000));
        int variant = 0;
        for (String suffix : List.of("翻唱", "Remix", "Live", "Acoustic", "Instrumental", "Karaoke",
                "Nightcore", "Sped Up", "Slowed", "Extended version", "男生版")) {
            String id = String.format(Locale.ROOT, "VID%08d", variant++);
            catalog.add(Source.MUSIC, row(id, audio.title() + " (" + suffix + ")", "彤大王", VIDEO_TYPE, 200_000));
        }
        catalog.add(Source.YOUTUBE, row(THIRD, audio.title(), "", "", 200_000));
        assertEquals(Status.NO_MATCH, search(catalog, Direction.VIDEO).status());
        assertEquals(List.of(THIRD), catalog.checked);
    }

    @Test
    public void deduplicatesSourcesAndTriesNextIfFirstCannotPlay() {
        Recording audio = row(AUDIO, "Gió đầu mùa", "Nguyễn A", AUDIO_TYPE, 100_000);
        TestCatalog catalog = new TestCatalog(audio);
        Recording denied = row(FIRST, "Gió đầu mùa", "Nguyễn A", VIDEO_TYPE, 150_000);
        Recording second = row(SECOND, "Gió đầu mùa (Lyric Video)", "Nguyễn A", OFFICIAL_MUSIC_TYPE, 102_000);
        catalog.add(Source.MORPHE, denied);
        catalog.add(Source.MUSIC, denied, second);
        catalog.add(Source.YOUTUBE, denied);
        catalog.playback.put(FIRST, new Playback(false, denied));
        assertEquals(SECOND, search(catalog, Direction.VIDEO).videoId());
        assertEquals(List.of(FIRST, SECOND), catalog.checked);
    }

    @Test
    public void nativeCounterpartPrecedesSearchAndReversePrefersActualAlbumAudio() {
        Recording audio = row(AUDIO, "별의 노래", "가수", AUDIO_TYPE, 200_000);
        Recording mv = row(FIRST, "별의 노래 (뮤직 비디오)", "가수", VIDEO_TYPE, 240_000);
        TestCatalog nativeCatalog = new TestCatalog(audio);
        nativeCatalog.counterparts = List.of(mv);
        nativeCatalog.playback.put(mv.id(), new Playback(true, mv));
        assertEquals(FIRST, search(nativeCatalog, Direction.VIDEO).videoId());
        assertTrue(nativeCatalog.sources.isEmpty());

        TestCatalog reverse = new TestCatalog(withAlbum(mv));
        reverse.add(Source.MORPHE, row(SECOND, "별의 노래", "가수", AUDIO_TYPE, 200_000));
        reverse.add(Source.MUSIC, withAlbum(audio), row(THIRD, "별의 노래 (Cover)", "가수", AUDIO_TYPE, 240_000));
        assertEquals(AUDIO, search(reverse, Direction.AUDIO).videoId());
    }

    @Test
    public void checksCollaboratorsAndIgnoresUnicodeWidthAndFormatting() {
        Recording source = new Recording(AUDIO, "夜のうた", List.of(new Artist("山田", "main"), new Artist("加藤", "guest")),
                "", "", "", "", false, AUDIO_TYPE, 200_000, true);
        TestCatalog catalog = new TestCatalog(source);
        Recording mv = new Recording(FIRST, "山田 - 夜のうた（Official Music Video） [ft. 加藤]",
                List.of(new Artist("山田", "main")), "", "", "", "", false, VIDEO_TYPE, 260_000, true);
        catalog.add(Source.MUSIC, row(SECOND, "夜のうた", "山田", VIDEO_TYPE, 250_000), mv);
        assertEquals(FIRST, search(catalog, Direction.VIDEO).videoId());
    }

    @Test
    public void networkApiAndCancellationDoNotReturnAnId() {
        TestCatalog catalog = new TestCatalog(row(AUDIO, "勇气", "棉子", AUDIO_TYPE, 200_000));
        catalog.failure = new SocketTimeoutException("fixture");
        assertEquals(Status.TIMEOUT, search(catalog, Direction.VIDEO).status());
        catalog.failure = null;
        catalog.badResponse = true;
        assertEquals(Status.SCHEMA_ERROR, search(catalog, Direction.VIDEO).status());

        catalog.badResponse = false;
        catalog.add(Source.MORPHE, row(FIRST, "勇气", "棉子", VIDEO_TYPE, 250_000));
        AtomicBoolean current = new AtomicBoolean(true);
        catalog.afterSearch = () -> current.set(false);
        Result result = new AudioVideoSearch(catalog, current::get)
                .find(AUDIO, AUDIO_TYPE, 200_000, Direction.VIDEO, null);
        assertEquals(Status.CANCELLED, result.status());
        assertTrue(catalog.checked.isEmpty());
    }

    @Test
    public void parsesNativePairsOnlyForCurrentVideoAndRetainsStructuredMusicMetadata() throws JSONException {
        JSONObject audio = panel(AUDIO, "勇气", "棉子", AUDIO_TYPE);
        JSONObject video = panel(FIRST, "勇气", "棉子", VIDEO_TYPE);
        JSONObject wrapper = new JSONObject().put("primaryRenderer", audio).put("counterpart",
                new JSONArray().put(new JSONObject().put("counterpartRenderer", video)));
        JSONObject payload = new JSONObject().put("contents", new JSONObject().put("playlistPanelVideoWrapperRenderer", wrapper));
        Native nativeInfo = AudioVideoSearchClient.parseNative(payload, AUDIO);
        assertEquals("棉子", nativeInfo.track().artists().get(0).name());
        assertEquals("artist-id", nativeInfo.track().artists().get(0).channelId());
        assertEquals("album-id", nativeInfo.track().albumId());
        assertEquals(200_000, nativeInfo.track().durationMs());
        assertEquals(FIRST, nativeInfo.counterparts().get(0).id());
        assertEquals(AUDIO, AudioVideoSearchClient.parseNative(payload, FIRST).counterparts().get(0).id());
        assertTrue(AudioVideoSearchClient.parseNative(payload, SECOND).counterparts().isEmpty());
    }

    @Test
    public void parsesIndependentYoutubeResultWithVerifiedOwnerAndDuration() throws JSONException {
        JSONObject owner = new JSONObject().put("runs", new JSONArray().put(new JSONObject()
                .put("text", "彤大王")
                .put("navigationEndpoint", new JSONObject().put("browseEndpoint",
                        new JSONObject().put("browseId", "official-channel")))));
        JSONObject row = new JSONObject().put("videoId", FIRST).put("title", text("下辈子还要和你成个家"))
                .put("lengthText", text("3:20")).put("ownerText", owner)
                .put("ownerBadges", new JSONArray().put(new JSONObject().put("metadataBadgeRenderer",
                        new JSONObject().put("style", "BADGE_STYLE_TYPE_VERIFIED_ARTIST"))));
        JSONObject payload = new JSONObject().put("contents", new JSONObject().put("videoRenderer", row));
        Recording parsed = AudioVideoSearchClient.parseSearch(payload, Source.YOUTUBE).get(0);
        assertTrue(parsed.verifiedChannel());
        assertEquals("彤大王", parsed.channel());
        assertEquals("official-channel", parsed.channelId());
        assertEquals(200_000, parsed.durationMs());
    }

    @Test
    public void checksAtMostFourPlayableCandidates() {
        Recording audio = row(AUDIO, "勇气", "棉子", AUDIO_TYPE, 200_000);
        TestCatalog catalog = new TestCatalog(audio);
        for (String id : List.of(FIRST, SECOND, THIRD, "EEEEEEEEEEE", "FFFFFFFFFFF")) {
            Recording video = row(id, "勇气", "棉子", VIDEO_TYPE, 240_000);
            catalog.add(Source.MUSIC, video);
            catalog.playback.put(id, new Playback(false, video));
        }
        assertEquals(Status.UNPLAYABLE, search(catalog, Direction.VIDEO).status());
        assertEquals(4, catalog.checked.size());
    }

    @Test
    public void nativeQueueMetadataKeepsChineseSearchWorkingWhenSourceEndpointsFail() {
        String title = "山茶花读不懂白玫瑰";
        Recording local = new Recording(AUDIO, title, List.of(), "", "", "Lil笑笑", "", false,
                AUDIO_TYPE, 200_000, true);
        TestCatalog catalog = new TestCatalog(local);
        catalog.nativeFailure = new RequestFailure(Status.HTTP_ERROR);
        catalog.sourceFailure = new SocketTimeoutException();
        catalog.providerFailures.put(Source.MORPHE, new SocketTimeoutException());
        // Independent catalog rows for the exact source ID link native display text to a performer.
        catalog.add(Source.MUSIC, row(AUDIO, title, "Lil笑笑", AUDIO_TYPE, 200_000),
                row(FIRST, title, "Lil笑笑", VIDEO_TYPE, 240_000));
        Result result = new AudioVideoSearch(catalog, () -> true)
                .find(AUDIO, AUDIO_TYPE, 200_000, Direction.VIDEO, null, local);
        assertEquals(FIRST, result.videoId());
        assertEquals(0, catalog.sourceChecks);
        assertEquals(List.of(Source.MORPHE, Source.MUSIC, Source.YOUTUBE), catalog.sources);

        TestCatalog stale = new TestCatalog(local);
        stale.nativeFailure = catalog.nativeFailure;
        stale.sourceFailure = catalog.sourceFailure;
        assertEquals(Status.METADATA_MISSING, new AudioVideoSearch(stale, () -> true)
                .find(SECOND, AUDIO_TYPE, 200_000, Direction.VIDEO, null, local).status());
        assertEquals(1, stale.sourceChecks);
        assertTrue(stale.sources.isEmpty());
    }

    @Test
    public void playerArtistConflictRejectsTheSearchWinner() {
        Recording source = row(AUDIO, "勇气", "棉子", AUDIO_TYPE, 200_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MORPHE, row(FIRST, source.title(), "棉子", VIDEO_TYPE, 245_000));
        catalog.add(Source.MUSIC, row(SECOND, source.title(), "棉子", OFFICIAL_MUSIC_TYPE, 200_000));
        catalog.playback.put(FIRST, new Playback(true, row(FIRST, source.title(), "其他歌手", VIDEO_TYPE, 245_000)));
        assertEquals(SECOND, search(catalog, Direction.VIDEO).videoId());
        assertEquals(List.of(FIRST, SECOND), catalog.checked);
    }

    @Test
    public void differentArtistIdsRequireLinkageAndDoNotRelyOnTopicOrVevoNames() {
        Recording source = new Recording(AUDIO, "勇气", List.of(new Artist("棉子", "topic-id")),
                "", "", "棉子 - Topic", "topic-id", false, AUDIO_TYPE, 200_000, true);
        TestCatalog catalog = new TestCatalog(source);
        Recording unlinked = new Recording(FIRST, "勇气 (Official Music Video)",
                List.of(new Artist("棉子", "unrelated-id")), "", "", "棉子VEVO", "unrelated-id",
                true, VIDEO_TYPE, 285_000, true);
        Recording linked = new Recording(SECOND, "勇气", List.of(new Artist("棉子", "topic-id")),
                "", "", "棉子VEVO", "vevo-id", false, "", 285_000, true);
        catalog.add(Source.MUSIC, unlinked, linked);
        catalog.playback.put(SECOND, new Playback(true, actual(linked, 285_000, VIDEO_TYPE)));
        assertEquals(SECOND, search(catalog, Direction.VIDEO).videoId());
        assertEquals(List.of(SECOND), catalog.checked);
    }

    @Test
    public void videoAndAudioWithBlankSearchMetadataCanBeConfirmedByPlayer() {
        Recording source = new Recording(AUDIO, "勇气", List.of(), "", "", "棉子", "artist-id",
                false, AUDIO_TYPE, 200_000, true);
        for (Direction direction : Direction.values()) {
            String sourceType = direction == Direction.AUDIO ? VIDEO_TYPE : AUDIO_TYPE;
            String targetType = direction == Direction.AUDIO ? AUDIO_TYPE : "";
            Recording track = new Recording(AUDIO, source.title(), List.of(), "", "", "棉子", "artist-id",
                    false, sourceType, 200_000, true);
            TestCatalog catalog = new TestCatalog(track);
            catalog.add(Source.YOUTUBE, new Recording(FIRST, "", List.of(), "", "", "", "",
                    false, "", 0, false));
            catalog.playback.put(FIRST, new Playback(true, new Recording(FIRST, track.title(), List.of(),
                    "", "", "棉子", "artist-id", false, targetType, 205_000, true)));
            assertEquals(FIRST, search(catalog, direction).videoId());
        }
    }

    @Test
    public void exactVersionWithSameNamedReleaseAndArtistLinkCanLackAlbumId() {
        Recording original = row(AUDIO, "勇气 (Acoustic)", "棉子", AUDIO_TYPE, 200_000);
        Recording source = new Recording(AUDIO, original.title(), original.artists(), "Unplugged", "",
                "", "", false, AUDIO_TYPE, 200_000, true);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, new Recording(FIRST, source.title(), source.artists(), "Unplugged", "",
                "", "", false, OFFICIAL_MUSIC_TYPE, 200_000, true));
        assertEquals(FIRST, search(catalog, Direction.VIDEO).videoId());
        catalog.playback.put(FIRST, new Playback(true, row(FIRST, "勇气 (Live)", "棉子", OFFICIAL_MUSIC_TYPE, 200_000)));
        assertNull(search(catalog, Direction.VIDEO).videoId());
    }

    @Test
    public void sourcePlayerDoesNotConsumeCandidateVerificationSlots() {
        Recording confirmed = row(AUDIO, "勇气", "棉子", AUDIO_TYPE, 200_000);
        TestCatalog catalog = new TestCatalog(confirmed);
        catalog.nativeFailure = new RequestFailure(Status.HTTP_ERROR);
        catalog.playback.put(AUDIO, new Playback(true, confirmed));
        for (String id : List.of(FIRST, SECOND, THIRD, "EEEEEEEEEEE")) {
            Recording item = row(id, "勇气", "棉子", VIDEO_TYPE, 210_000);
            catalog.add(Source.MUSIC, item);
            if (!id.startsWith("E")) catalog.playback.put(id, new Playback(false, item));
        }
        assertEquals("EEEEEEEEEEE", search(catalog, Direction.VIDEO).videoId());
        assertEquals(1, catalog.sourceChecks);
        assertEquals(4, catalog.checked.size());
    }

    @Test
    public void httpAndBudgetHaveDistinctStatuses() {
        TestCatalog catalog = new TestCatalog(row(AUDIO, "勇气", "棉子", AUDIO_TYPE, 200_000));
        catalog.failure = new RequestFailure(Status.HTTP_ERROR);
        assertEquals(Status.HTTP_ERROR, search(catalog, Direction.VIDEO).status());
        catalog.failure = new RequestFailure(Status.BUDGET_EXHAUSTED);
        assertEquals(Status.BUDGET_EXHAUSTED, search(catalog, Direction.VIDEO).status());
    }

    @Test
    public void labelOnlyCandidateFromReportedTrackReachesPlayerDespiteMorpheSchemaError() {
        Recording source = row("2R6z2-Mw-Yo", "99次我爱他", "很美味", AUDIO_TYPE, 188_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.providerFailures.put(Source.MORPHE, new RequestFailure(Status.SCHEMA_ERROR));
        Recording label = new Recording(FIRST, "很美味 - 99次我爱他 (Official Music Video)", List.of(),
                "", "", "Example Records", "label-channel", true, "", 226_000, false);
        catalog.add(Source.YOUTUBE, label);
        catalog.playback.put(FIRST, new Playback(true, new Recording(FIRST, source.title(), List.of(),
                "", "", "很美味", source.artists().get(0).channelId(), false, VIDEO_TYPE, 226_000, true)));

        assertEquals(FIRST, search(catalog, Direction.VIDEO).videoId());
        assertEquals(List.of(Source.MORPHE, Source.MUSIC, Source.YOUTUBE), catalog.sources);
        assertEquals(List.of(FIRST), catalog.checked);

        // A label and a matching title alone do not establish the performer after verification.
        catalog.playback.put(FIRST, new Playback(true, actual(label, 226_000, VIDEO_TYPE)));
        assertEquals(Status.PARTIAL_NO_MATCH, search(catalog, Direction.VIDEO).status());
    }

    @Test
    public void musicUserChannelDoesNotBecomeAStructuredArtistCredit() throws JSONException {
        JSONObject panel = panel(AUDIO, "99次我爱他", "很美味", AUDIO_TYPE);
        JSONObject byline = panel.getJSONObject("playlistPanelVideoRenderer").getJSONObject("longBylineText");
        byline.put("runs", new JSONArray()
                .put(browse("Example Records", "label-channel", "MUSIC_PAGE_TYPE_USER_CHANNEL"))
                .put(browse("很美味", "artist-id", "MUSIC_PAGE_TYPE_ARTIST")));
        Recording track = AudioVideoSearchClient.parseNative(new JSONObject().put("contents", panel), AUDIO).track();
        assertEquals("label-channel", track.channelId());
        assertEquals(List.of(new Artist("很美味", "artist-id")), track.artists());
    }

    @Test
    public void publisherBadgeCannotReconcileConflictingStructuredArtistIds() {
        String name = "很美味";
        Recording source = new Recording(AUDIO, "99次我爱他", List.of(new Artist(name, "artist-original")),
                "", "", "Example Records", "same-label", true, AUDIO_TYPE, 188_000, true);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, new Recording(FIRST, source.title(),
                List.of(new Artist(name, "different-artist")), "", "", "Example Records",
                "same-label", true, VIDEO_TYPE, 188_000, true));
        assertEquals(Status.NO_MATCH, search(catalog, Direction.VIDEO).status());
        assertEquals(List.of(FIRST), catalog.checked);
    }

    @Test
    public void sameVideoCanCombinePublisherAndStructuredArtistRows() {
        Recording source = row(AUDIO, "99次我爱他", "很美味", AUDIO_TYPE, 188_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, row(FIRST, source.title(), "很美味", VIDEO_TYPE, 224_000));
        Recording label = new Recording(FIRST, source.title(), List.of(), "", "", "Example Records",
                "label-channel", false, "", 224_000, false);
        catalog.add(Source.YOUTUBE, label);
        catalog.playback.put(FIRST, new Playback(true, actual(label, 224_000, VIDEO_TYPE)));
        assertEquals(FIRST, search(catalog, Direction.VIDEO).videoId());
    }

    @Test
    public void lastSlotGoesToBetterEvidenceInsteadOfUnconditionallyReservingAWeakCandidate() {
        Recording source = row(AUDIO, "99次我爱他", "很美味", AUDIO_TYPE, 188_000);
        TestCatalog catalog = new TestCatalog(source);
        for (String id : List.of(FIRST, SECOND, THIRD, "EEEEEEEEEEE")) {
            Recording candidate = row(id, source.title(), "很美味", VIDEO_TYPE, 224_000);
            catalog.add(Source.MUSIC, candidate);
            catalog.playback.put(id, new Playback(id.startsWith("E"), candidate));
        }
        catalog.add(Source.YOUTUBE, new Recording("FFFFFFFFFFF", source.title(), List.of(),
                "", "", "Example Records", "label-channel", true, "", 0, false));
        assertEquals("EEEEEEEEEEE", search(catalog, Direction.VIDEO).videoId());
        assertEquals(List.of(FIRST, SECOND, THIRD, "EEEEEEEEEEE"), catalog.checked);
    }

    @Test
    public void distinguishesPartialAndCompleteNoMatchFromCompleteFailure() {
        TestCatalog catalog = new TestCatalog(row(AUDIO, "99次我爱他", "很美味", AUDIO_TYPE, 188_000));
        assertEquals(Status.NO_MATCH, search(catalog, Direction.VIDEO).status());
        catalog.providerFailures.put(Source.MORPHE, new RequestFailure(Status.INVALID_JSON));
        assertEquals(Status.PARTIAL_NO_MATCH, search(catalog, Direction.VIDEO).status());
        catalog.failure = new RequestFailure(Status.INVALID_JSON);
        assertEquals(Status.INVALID_JSON, search(catalog, Direction.VIDEO).status());
    }

    @Test
    public void distinguishesResponseLimitInvalidJsonAndMissingSchema() throws IOException {
        int[] received = {0};
        assertEquals(Status.RESPONSE_TOO_LARGE, assertThrows(RequestFailure.class,
                () -> AudioVideoSearchClient.readResponse(new ByteArrayInputStream(new byte[1_048_577]),
                        "MUSIC", received, () -> {})).status);
        assertEquals(1_048_577, received[0]);
        assertEquals(Status.INVALID_JSON, assertThrows(RequestFailure.class,
                () -> readFixture("{\"contents\":")).status);
        assertEquals(Status.INVALID_JSON, assertThrows(RequestFailure.class,
                () -> readFixture("<html>not JSON</html>")).status);
        assertEquals(Status.SCHEMA_ERROR, assertThrows(RequestFailure.class,
                () -> readFixture("{\"responseContext\":{}}")).status);
        assertNotNull(readFixture("{\"contents\":{}}"));
        assertNotNull(readFixture("{\"contents\":[]}"));
        assertEquals("application/json", AudioVideoSearchClient.safeContentType("Application/JSON; private=secret"));
        assertEquals("unknown", AudioVideoSearchClient.safeContentType("text/html\r\nheader"));
    }

    private static JSONObject readFixture(String json) throws IOException {
        return AudioVideoSearchClient.readResponse(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)),
                "MUSIC", new int[1], () -> {});
    }

    @Test
    public void guiXunAnnotationsOnlyAdmitCandidatesWithinExistingPlayerBudget() {
        Recording source = row("CIok9-6s6ks", "归寻", "等什么君", AUDIO_TYPE, 195_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.providerFailures.put(Source.MORPHE, new RequestFailure(Status.RESPONSE_TOO_LARGE));
        String[] ids = {"cq9hEYcYI4E", "7XgFvaa5NEA", "ScRbB7ovaFY", "WvHKbpywdbg"};
        String[] titles = {"歸尋 | Quay về tìm [Vietsub]", "Gui Xun [Pinyin]",
                "归寻【动态歌词】", "歸尋【Vietsub + 官方MV】"};
        long[] durations = {195_000, 196_000, 193_000, 193_000};
        for (int index = 0; index < ids.length; index++) {
            catalog.add(Source.YOUTUBE, row(ids[index], titles[index], "等什么君",
                    OFFICIAL_MUSIC_TYPE, durations[index]));
        }
        // Synthetic PLAYER metadata. The real device report supplied no PLAYER titles or credits.
        catalog.playback.put(ids[0], new Playback(true,
                row(ids[0], "歸尋", "等什么君", OFFICIAL_MUSIC_TYPE, 195_000)));
        catalog.playback.put(ids[1], new Playback(true,
                row(ids[1], "归寻", "別的歌手", OFFICIAL_MUSIC_TYPE, 196_000)));
        catalog.playback.put(ids[2], new Playback(true,
                row(ids[2], "归寻", "等什么君", OFFICIAL_MUSIC_TYPE, 200_001)));
        catalog.playback.put(ids[3], new Playback(true,
                row(ids[3], "归寻", "等什么君", OFFICIAL_MUSIC_TYPE, 193_000)));

        Result result = guiXunSearch(catalog);
        assertEquals(ids[3], result.videoId());
        assertEquals(List.of(ids), catalog.checked);
        assertEquals(List.of(Source.values()), catalog.sources);
        assertEquals(0, catalog.sourceChecks);
    }

    @Test
    public void guiXunHintsDoNotEquateChineseTitleFragmentsOrRemixes() {
        Recording source = row("CIok9-6s6ks", "归寻", "等什么君", AUDIO_TYPE, 195_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.YOUTUBE, row(FIRST, "歸尋 / 另一首歌", "等什么君", OFFICIAL_MUSIC_TYPE, 195_000),
                row(SECOND, "归寻 (Remix) [Vietsub]", "等什么君", OFFICIAL_MUSIC_TYPE, 195_000),
                row(THIRD, "Gui Xun cover [Pinyin]", "等什么君", OFFICIAL_MUSIC_TYPE, 195_000));
        assertEquals(Status.NO_MATCH, guiXunSearch(catalog).status());
        assertTrue(catalog.checked.isEmpty());
    }

    @Test
    public void exactSearchRowSurvivesDuplicateWithAnnotatedTitle() {
        Recording source = row("CIok9-6s6ks", "归寻", "等什么君", AUDIO_TYPE, 195_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, row(FIRST, "歸尋 (Gui Xun) [Vietsub]", "等什么君",
                OFFICIAL_MUSIC_TYPE, 195_000));
        Recording exact = row(FIRST, "归寻", "等什么君", OFFICIAL_MUSIC_TYPE, 195_000);
        catalog.add(Source.YOUTUBE, exact);
        catalog.playback.put(FIRST, new Playback(true, exact));
        assertEquals(FIRST, guiXunSearch(catalog).videoId());
        assertEquals(List.of(FIRST), catalog.checked);
    }

    @Test
    public void guiXunDeviceTitlesReachPlayerWithTheirOriginalSearchMetadata() {
        Recording source = row("CIok9-6s6ks", "归寻", "等什么君", AUDIO_TYPE, 195_000);
        TestCatalog catalog = new TestCatalog(source);
        Recording chineseStyle = row("cq9hEYcYI4E", "【中國風】等什麼君 - 歸尋「前塵往事筆觸 不過酒壹壺」 【動態歌詞】♪",
                "", OFFICIAL_MUSIC_TYPE, 195_000);
        Recording bilingual = row("7XgFvaa5NEA", "[Vietsub + Pinyin] Quy Tầm - Đẳng Thập Yêu Quân || 归寻  - 等什么君",
                "", OFFICIAL_MUSIC_TYPE, 196_000);
        Recording artistSuffix = row("0JZqACKZFvU", "歸尋 - 等什麼君 【動態歌詞】",
                "", OFFICIAL_MUSIC_TYPE, 195_000);
        catalog.add(Source.MUSIC, chineseStyle, bilingual);
        catalog.add(Source.YOUTUBE, artistSuffix);
        for (Recording advertised : List.of(chineseStyle, bilingual, artistSuffix)) {
            catalog.playback.put(advertised.id(), new Playback(false, null));
        }

        assertEquals(Status.UNPLAYABLE, guiXunSearch(catalog).status());
        assertEquals(List.of(chineseStyle.id(), bilingual.id(), artistSuffix.id()), catalog.checked);

        // PLAYER may return the full display title. A verified artist link is still required.
        catalog.playback.put(chineseStyle.id(), new Playback(true, row(chineseStyle.id(), chineseStyle.title(),
                "等什么君", VIDEO_TYPE, 200_001)));
        catalog.playback.put(bilingual.id(), new Playback(true, row(bilingual.id(), bilingual.title(),
                "其他歌手", VIDEO_TYPE, 196_000)));
        catalog.playback.put(artistSuffix.id(), new Playback(true, row(artistSuffix.id(), artistSuffix.title(),
                "等什么君", OFFICIAL_MUSIC_TYPE, 200_000)));
        catalog.checked.clear();
        assertEquals(artistSuffix.id(), guiXunSearch(catalog).videoId());
        assertEquals(List.of(chineseStyle.id(), bilingual.id(), artistSuffix.id()), catalog.checked);

        // The same title and associated name text cannot establish a missing PLAYER artist link.
        catalog.playback.put(artistSuffix.id(), new Playback(true, artistSuffix));
        assertNull(guiXunSearch(catalog).videoId());
    }

    @Test
    public void guiXunRejectsWrongArtistPrefixAndArbitraryTitleFragments() {
        Recording source = row("CIok9-6s6ks", "归寻", "等什么君", AUDIO_TYPE, 195_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, row(FIRST, "【中國風】不相干 - 歸尋 【動態歌詞】",
                "", OFFICIAL_MUSIC_TYPE, 195_000));
        catalog.add(Source.YOUTUBE, row(SECOND, "歸尋別曲 - 等什麼君 【動態歌詞】",
                "", OFFICIAL_MUSIC_TYPE, 195_000));
        assertEquals(Status.NO_MATCH, guiXunSearch(catalog).status());
        assertTrue(catalog.checked.isEmpty());
    }

    @Test
    public void morpheProjectsMetadataFromAResponseAboveTwoMiB() throws IOException {
        byte[] payload = ("{\"tracking\":\"" + "x".repeat(2_097_152)
                + "\",\"contents\":{\"musicCardShelfRenderer\":{\"title\":{\"simpleText\":\"归寻\"},"
                + "\"onTap\":{\"watchEndpoint\":{\"videoId\":\"" + FIRST + "\"}}}}}")
                .getBytes(StandardCharsets.UTF_8);
        int[] read = {0};
        JSONObject response = AudioVideoSearchClient.readResponse(new ByteArrayInputStream(payload),
                "MORPHE", read, () -> {});
        assertEquals(payload.length, read[0]);
        assertEquals(FIRST, AudioVideoSearchClient.parseSearch(response, Source.MORPHE).get(0).id());

        for (String stage : List.of("MUSIC", "YOUTUBE", "NEXT", "PLAYER", "SOURCE_PLAYER")) {
            int[] bounded = {0};
            assertEquals(Status.RESPONSE_TOO_LARGE, assertThrows(RequestFailure.class,
                    () -> AudioVideoSearchClient.readResponse(new ByteArrayInputStream(payload),
                            stage, bounded, () -> {})).status);
            assertEquals(1_048_577, bounded[0]);
        }
        byte[] over = ("{\"unknown\":\"" + "x".repeat(AudioVideoSearchClient.MAX_MORPHE_SCAN_BYTES) + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        int[] bounded = {0};
        assertEquals(Status.RESPONSE_TOO_LARGE, assertThrows(RequestFailure.class,
                () -> AudioVideoSearchClient.readResponse(new ByteArrayInputStream(over),
                        "MORPHE", bounded, () -> {})).status);
        assertEquals(AudioVideoSearchClient.MAX_MORPHE_SCAN_BYTES + 1, bounded[0]);
    }

    @Test
    public void oversizedTokensAndDeepSideDataDoNotHideLaterRows() throws IOException {
        String card = "{\"musicCardShelfRenderer\":{\"title\":{\"simpleText\":\"Moon\"},"
                + "\"subtitle\":{\"simpleText\":\"" + "y".repeat(32_000) + "\"},"
                + "\"onTap\":{\"watchEndpoint\":{\"videoId\":\"" + FIRST + "\"}}}}";
        String data = "{\"contents\":[{\"" + "x".repeat(32_000) + "\":\"ignored\"},"
                + "[".repeat(45) + "null" + "]".repeat(45) + "," + card + "]}";
        AudioVideoSearchClient.ProjectionStats stats = new AudioVideoSearchClient.ProjectionStats();
        JSONObject parsed = AudioVideoSearchClient.readResponse(
                new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)), "MORPHE", new int[1], () -> {}, stats);
        assertEquals(List.of(FIRST), AudioVideoSearchClient.parseSearch(parsed, Source.MORPHE).stream()
                .map(Recording::id).toList());
        assertEquals(2, stats.oversizedTokens);
        assertTrue(stats.skippedDepth > 0);
        assertFalse(stats.wireLimit);
    }

    @Test
    public void projectionBudgetSkipsOverfullRowWithoutEatingTheNextCandidate() throws IOException {
        String large = "\"text\":\"" + "x".repeat(1_800) + "\"";
        List<String> runs = new ArrayList<>();
        for (int i = 0; i < 25; i++) runs.add("{" + large + "}");
        String textRuns = "{\"runs\":[" + String.join(",", runs) + "]}";
        String bad = "{\"musicCardShelfRenderer\":{\"title\":" + textRuns
                + ",\"subtitle\":{\"runs\":[" + String.join(",", java.util.Collections.nCopies(25, textRuns)) + "]}}}";
        String good = "{\"musicCardShelfRenderer\":{\"onTap\":{\"watchEndpoint\":{\"videoId\":\"" + FIRST + "\"}}}}";
        String data = "{\"contents\":[" + bad + "," + good + "]}";
        AudioVideoSearchClient.ProjectionStats stats = new AudioVideoSearchClient.ProjectionStats();
        JSONObject parsed = AudioVideoSearchClient.readResponse(
                new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)), "MORPHE", new int[1], () -> {}, stats);
        assertEquals(FIRST, AudioVideoSearchClient.parseSearch(parsed, Source.MORPHE).get(0).id());
        assertTrue(stats.skippedCharacters > 0);
        assertTrue(stats.skippedNodes > 0);
        assertFalse(stats.wireLimit);
    }

    @Test
    public void musicListItemModelProjectsOnlyPlaybackMetadata() throws IOException {
        String raw = """
                {"contents":{"musicListItemWrapperModel":{"musicListItemData":{
                  "title":"澤國同學 - 八千裡路明月照「揮筆生花問桀驁 也敢與月爭高」【動態歌詞/PinyinLyrics】♪",
                  "subtitle":"视频 • ORT Music",
                  "onTap":{"innertubeCommand":{"watchEndpoint":{"videoId":"%s",
                    "watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{
                      "musicVideoType":"MUSIC_VIDEO_TYPE_UGC"}}}}}
                }}}}
                """.formatted(FIRST);
        JSONObject projected = AudioVideoSearchClient.readResponse(
                new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)), "MORPHE", new int[1], () -> {});
        Recording item = AudioVideoSearchClient.parseSearch(projected, Source.MORPHE).get(0);
        assertEquals(FIRST, item.id());
        assertEquals(USER_MUSIC_TYPE, item.type());
        assertEquals("ORT Music", item.channel());
        assertTrue(item.artists().isEmpty());
        assertEquals(0, item.durationMs());

        Recording source = row(AUDIO, "八千里路明月照", "泽国同学", AUDIO_TYPE, 187_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MORPHE, item);
        catalog.playback.put(FIRST, new Playback(false, null));
        AudioVideoSearch search = new AudioVideoSearch(catalog, () -> true, 0,
                title -> title.replace("澤國同學", "泽国同学").replace("裡", "里"), title -> null);
        assertEquals(Status.UNPLAYABLE, search.find(AUDIO, AUDIO_TYPE, 187_000, Direction.VIDEO, null).status());
        assertEquals(List.of(FIRST), catalog.checked);
    }

    @Test
    public void sessionUsesOnlyFreshNativeMusicPlayerHeadersOnItsOrigin() {
        String endpoint = AudioVideoSearchClient.verificationEndpoint("https://youtubei.googleapis.com/youtubei/v1/player?alt=proto");
        assertEquals("https://youtubei.googleapis.com/youtubei/v1/player", endpoint);
        assertEquals("https://youtubei.googleapis.com/youtubei/v1/get_watch",
                AudioVideoSearchClient.verificationEndpoint("https://youtubei.googleapis.com/youtubei/v1/get_watch?alt=proto"));
        assertNull(AudioVideoSearchClient.verificationEndpoint("https://youtubei.googleapis.com/youtubei/v1/get_watch_extra"));
        assertNull(AudioVideoSearchClient.verificationEndpoint("https://example.com/youtubei/v1/get_watch"));
        assertNull(AudioVideoSearchClient.verificationEndpoint("https://music.youtube.com.example/youtubei/v1/player"));
        assertNull(AudioVideoSearchClient.verificationEndpoint("https://music.youtube.com/youtubei/v1/search"));
        assertNull(AudioVideoSearchClient.verificationEndpoint("https://youtubei.googleapis.com:8443/youtubei/v1/player"));
        assertNull(AudioVideoSearchClient.sessionFor(endpoint, Map.of("cookie", "test-session"), 100));
        assertNull(AudioVideoSearchClient.sessionFor(endpoint,
                Map.of("Authorization", "Bearer test-session", "X-YouTube-Client-Name", "1"), 100));
        AudioVideoSearchClient.PlayerSession session = AudioVideoSearchClient.sessionFor(endpoint,
                Map.of("authorization", "Bearer test-session", "X-YouTube-Client-Name", "21",
                        "x-goog-visitor-id", "test-visitor", "x-goog-pageid", "test-page"), 100);
        assertNotNull(session);
        assertEquals(endpoint, session.endpoint());
        assertEquals("test-visitor", session.visitor());
        assertTrue(session.fresh(119_999));
        assertFalse(session.fresh(120_100));
        assertFalse(session.toString().contains("test-session"));
    }

    @Test
    public void quotedLyricsAndExactDisplayArtistAdmitTheReportedSearchWithoutKeepingDj() {
        Recording source = row(AUDIO, "八千里路明月照", "泽国同学", AUDIO_TYPE, 187_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, row(FIRST, "【歌词】泽国同学：《八千里路明月照》『引文』♪", "", OFFICIAL_MUSIC_TYPE, 188_000),
                row(SECOND, "《八千里路明月照》 泽国同学“引文”", "", OFFICIAL_MUSIC_TYPE, 188_000),
                row(THIRD, "八千里路明月照 (DJ鹏版)", "泽国同学", OFFICIAL_MUSIC_TYPE, 169_000));
        catalog.playback.put(FIRST, new Playback(false, null));
        catalog.playback.put(SECOND, new Playback(true, row(SECOND, source.title(), "泽国同学", OFFICIAL_MUSIC_TYPE, 188_000)));
        assertEquals(SECOND, search(catalog, Direction.VIDEO).videoId());
        assertEquals(List.of(FIRST, SECOND), catalog.checked);
    }

    @Test
    public void decoratedLatinTitleRequiresMatchingPlayerEvidence() {
        Recording source = row(AUDIO, "Mar Abierto", "Luna", AUDIO_TYPE, 187_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.YOUTUBE, row(FIRST, "[Lyrics] Luna — Mar Abierto «en otra orilla»", "", OFFICIAL_MUSIC_TYPE, 188_000),
                row(SECOND, "Mar Abierto (DJ)", "Luna", OFFICIAL_MUSIC_TYPE, 188_000),
                row(THIRD, "Otra canción «Mar Abierto»", "Luna", OFFICIAL_MUSIC_TYPE, 188_000));
        catalog.playback.put(FIRST, new Playback(true, row(FIRST, source.title(), "Other artist", OFFICIAL_MUSIC_TYPE, 188_000)));
        assertNull(search(catalog, Direction.VIDEO).videoId());
        assertEquals(List.of(FIRST), catalog.checked);
    }

    @Test
    public void parsesPlayerStatusWithoutInventingCreditsOrMediaType() throws Exception {
        String ok = "{\"playabilityStatus\":{\"status\":\"OK\"},\"videoDetails\":{\"videoId\":\"" + FIRST
                + "\",\"title\":\"归寻\",\"author\":\"Publisher\",\"channelId\":\"label\",\"lengthSeconds\":\"195\"}}";
        Playback playback = playerFixture(ok, FIRST);
        assertTrue(playback.playable());
        assertTrue(playback.metadata().artists().isEmpty());
        assertEquals("", playback.metadata().type());
        assertEquals(195_000, playback.metadata().durationMs());
        assertEquals(Status.SCHEMA_ERROR, assertThrows(RequestFailure.class, () -> playerFixture(ok, SECOND)).status);
        assertEquals(Status.METADATA_MISSING, assertThrows(RequestFailure.class,
                () -> playerFixture("{\"playabilityStatus\":{\"status\":\"OK\"}}", FIRST)).status);
        assertEquals(Status.AUTH_REQUIRED, assertThrows(RequestFailure.class,
                () -> playerFixture("{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
                        + "\"reason\":\"Please sign in\"}}", FIRST)).status);
        assertEquals(Status.CLIENT_ERROR, assertThrows(RequestFailure.class,
                () -> playerFixture("{\"playabilityStatus\":{\"status\":\"UNPLAYABLE\","
                        + "\"reason\":\"Watch on YouTube\",\"secret\":\"ignored\"}}", FIRST)).status);
    }

    @Test
    public void nativeWatchExtractsOnlyPlayerSegmentAndKeepsAccessDenials() throws IOException {
        String ok = "{\"playerResponse\":{\"playabilityStatus\":{\"status\":\"OK\"},"
                + "\"videoDetails\":{\"videoId\":\"" + FIRST + "\"}}}";
        String next = "{\"watchNextResponse\":{\"playabilityStatus\":{\"status\":\"OK\"}}}";
        assertTrue(watchFixture("[" + next + "," + ok + "]").playable());
        assertEquals(Status.SCHEMA_ERROR, assertThrows(RequestFailure.class,
                () -> watchFixture("[" + next + "]")).status);
        assertEquals(Status.SCHEMA_ERROR, assertThrows(RequestFailure.class,
                () -> watchFixture("[" + ok + "," + ok + "]")).status);
        assertEquals(Status.AUTH_REQUIRED, assertThrows(RequestFailure.class,
                () -> watchFixture("[{\"playerResponse\":{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
                        + "\"reason\":\"Please sign in\"}}}]")).status);
        assertFalse(watchFixture("[{\"playerResponse\":{\"playabilityStatus\":{\"status\":\"AGE_CHECK_REQUIRED\"}}}]")
                .playable());
        assertEquals(Status.CLIENT_ERROR, assertThrows(RequestFailure.class,
                () -> watchFixture("[{\"playerResponse\":{\"playabilityStatus\":{\"status\":\"UNPLAYABLE\","
                        + "\"reason\":\"The page needs to be reloaded.\"}}}]")).status);
    }

    @Test
    public void authenticationFailureIsReportedWithoutSelectingTheCandidate() {
        Recording source = row(AUDIO, "Music", "Artist", AUDIO_TYPE, 190_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, row(FIRST, "Music", "Artist", VIDEO_TYPE, 190_000));
        catalog.playbackFailure = new RequestFailure(Status.AUTH_REQUIRED);
        Result result = search(catalog, Direction.VIDEO);
        assertEquals(Status.AUTH_REQUIRED, result.status());
        assertNull(result.videoId());
        assertNull(result.evidence());
    }

    private static Playback watchFixture(String json) throws IOException {
        JSONObject response = AudioVideoSearchClient.readWatchResponse(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), new int[1], () -> {});
        return AudioVideoSearchClient.parsePlayback(response, FIRST, 0);
    }

    private static Playback playerFixture(String json, String id) throws IOException {
        JSONObject response = AudioVideoSearchClient.readResponse(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), "PLAYER", new int[1], () -> {});
        return AudioVideoSearchClient.parsePlayback(response, id, 0);
    }

    @Test
    public void durableEvidenceRequiresTrustedNextAndIndependentPlayerCredits() {
        Recording source = row(AUDIO, "Song", "Artist", AUDIO_TYPE, 190_000);
        Recording clip = row(FIRST, "Song", "Artist", OFFICIAL_MUSIC_TYPE, 195_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, clip);
        SmartVideoCache.Mapping mapping = search(catalog, Direction.VIDEO).evidence();
        assertNotNull(mapping);
        assertEquals(AUDIO, mapping.audioId());
        assertEquals(FIRST, mapping.videoId());
        assertEquals("MUSIC", mapping.source());
        assertEquals(195_000, mapping.videoMs());
        assertFalse(mapping.manual());
        assertNull(mapping.offsetMs());

        // A playable response may still lack independent performer evidence.
        catalog.playback.put(FIRST, new Playback(true, actual(clip, 195_000, OFFICIAL_MUSIC_TYPE)));
        Result weaker = search(catalog, Direction.VIDEO);
        assertEquals(FIRST, weaker.videoId());
        assertNull(weaker.evidence());

        // A result reconstructed from RAM or from discovery also needs trusted source credits.
        catalog.playback.put(FIRST, new Playback(true, clip));
        catalog.nativeFailure = new RequestFailure(Status.HTTP_ERROR);
        Result withoutNext = new AudioVideoSearch(catalog, () -> true)
                .find(AUDIO, AUDIO_TYPE, 190_000, Direction.VIDEO, FIRST, source);
        assertEquals(FIRST, withoutNext.videoId());
        assertNull(withoutNext.evidence());
    }

    @Test
    public void nativeCounterpartWithConflictingTitleIsNeverSelected() {
        Recording source = row(AUDIO, "Song", "Artist", AUDIO_TYPE, 190_000);
        Recording unrelated = row(FIRST, "Different title", "Artist", VIDEO_TYPE, 190_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.counterparts = List.of(unrelated);
        catalog.playback.put(FIRST, new Playback(true, unrelated));
        Result result = search(catalog, Direction.VIDEO);
        assertNull(result.videoId());
        assertNull(result.evidence());
        assertTrue(catalog.checked.isEmpty());
    }

    @Test
    public void cachedLinksRevalidateInBothDirectionsWithoutDiscoveryCalls() {
        Recording audio = row(AUDIO, "Song", "Artist", AUDIO_TYPE, 190_000);
        Recording video = row(FIRST, "Song", "Artist", OFFICIAL_MUSIC_TYPE, 195_000);
        TestCatalog catalog = new TestCatalog(audio);
        catalog.playback.put(AUDIO, new Playback(true, audio));
        catalog.playback.put(FIRST, new Playback(true, video));
        SmartVideoCache.Mapping pair = cachePair();
        List<SmartVideoCache.Mapping> invalidated = new ArrayList<>();
        assertEquals(pair, new AudioVideoSearch(catalog, () -> true)
                .revalidateCache(Direction.VIDEO, List.of(pair), invalidated::add));
        assertEquals(pair, new AudioVideoSearch(catalog, () -> true)
                .revalidateCache(Direction.AUDIO, List.of(pair), invalidated::add));
        assertEquals(List.of(FIRST, AUDIO), catalog.checked);
        assertTrue(catalog.sources.isEmpty());
        assertTrue(invalidated.isEmpty());
    }

    @Test
    public void temporaryFailuresPreserveCacheAndOnlyConfirmedConflictsInvalidate() {
        Recording audio = row(AUDIO, "Song", "Artist", AUDIO_TYPE, 190_000);
        TestCatalog catalog = new TestCatalog(audio);
        SmartVideoCache.Mapping pair = cachePair();
        List<SmartVideoCache.Mapping> invalidated = new ArrayList<>();
        catalog.playbackFailure = new SocketTimeoutException();
        assertNull(new AudioVideoSearch(catalog, () -> true)
                .revalidateCache(Direction.VIDEO, List.of(pair), invalidated::add));
        catalog.playbackFailure = null;
        assertNull(new AudioVideoSearch(catalog, () -> true)
                .revalidateCache(Direction.VIDEO, List.of(pair), invalidated::add));
        assertTrue(invalidated.isEmpty());

        catalog.playback.put(FIRST, new Playback(true,
                row(FIRST, "Song", "Different artist", OFFICIAL_MUSIC_TYPE, 195_000)));
        assertNull(new AudioVideoSearch(catalog, () -> true)
                .revalidateCache(Direction.VIDEO, List.of(pair), invalidated::add));
        assertEquals(List.of(pair), invalidated);
    }

    @Test
    public void failedCacheCheckDoesNotRepeatPlayerOrConsumeDiscovery() {
        Recording audio = row(AUDIO, "Song", "Artist", AUDIO_TYPE, 190_000);
        TestCatalog catalog = new TestCatalog(audio) {
            @Override public Playback cachedPlayback(String id) throws IOException {
                checked.add(id);
                throw new SocketTimeoutException();
            }
        };
        catalog.add(Source.MUSIC, row(FIRST, "Song", "Artist", VIDEO_TYPE, 195_000));
        catalog.add(Source.YOUTUBE, row(SECOND, "Song", "Artist", OFFICIAL_MUSIC_TYPE, 195_000));
        AudioVideoSearch search = new AudioVideoSearch(catalog, () -> true);
        assertNull(search.revalidateCache(Direction.VIDEO, List.of(cachePair()), pair -> fail()));
        assertEquals(SECOND, search.find(AUDIO, AUDIO_TYPE, 190_000, Direction.VIDEO, null).videoId());
        assertEquals(List.of(FIRST, SECOND), catalog.checked);
        assertEquals(List.of(Source.values()), catalog.sources);
    }

    @Test
    public void nativeArtistSurvivesIndependentPublisherMetadata() {
        Recording local = row(AUDIO, "99次我爱他", "很美味", AUDIO_TYPE, 188_000);
        Recording publisher = new Recording(AUDIO, local.title(), List.of(), "", "",
                "Distributor", "publisher-id", true, AUDIO_TYPE, 188_000, true);
        TestCatalog catalog = new TestCatalog(publisher);
        catalog.add(Source.MUSIC, row(FIRST, local.title(), "很美味", VIDEO_TYPE, 200_000));
        Result result = new AudioVideoSearch(catalog, () -> true)
                .find(AUDIO, AUDIO_TYPE, 188_000, Direction.VIDEO, null, local);
        assertEquals(FIRST, result.videoId());
    }

    @Test
    public void localVersionLabelsCannotTurnAnOrdinaryRecordingIntoARemix() {
        for (String version : List.of("ريمكس", "รีมิกซ์", "ремикс", "リミックス", "리믹스", "重混", "新版")) {
            Recording local = row(AUDIO, "Bình yên", "Artist", AUDIO_TYPE, 190_000);
            TestCatalog catalog = new TestCatalog(local);
            catalog.add(Source.MUSIC, row(FIRST, "Bình yên (" + version + ")", "Artist", VIDEO_TYPE, 190_000));
            assertNull(search(catalog, Direction.VIDEO).videoId());
        }
    }

    private static SmartVideoCache.Mapping cachePair() {
        return new SmartVideoCache.Mapping(AUDIO, FIRST, OFFICIAL_MUSIC_TYPE, "Song", "Artist", "artist-Artist",
                190_000, 195_000, "MUSIC", "verified_player_ordinary", false, null);
    }

    private static Result guiXunSearch(TestCatalog catalog) {
        // Android's ICU is mocked in JVM tests. Supply only the transforms used by this fixture.
        return new AudioVideoSearch(catalog, () -> true, 0,
                text -> text.replace("歸尋", "归寻").replace("等什麼君", "等什么君"), text -> text.equals("归寻") ? "guī xún" : null)
                .find(catalog.source.id(), AUDIO_TYPE, 195_000, Direction.VIDEO, null);
    }

    private static JSONObject panel(String id, String title, String artist, String type) throws JSONException {
        JSONObject config = new JSONObject().put("watchEndpointMusicConfig", new JSONObject().put("musicVideoType", type));
        JSONObject watch = new JSONObject().put("videoId", id).put("watchEndpointMusicSupportedConfigs", config);
        JSONObject byline = new JSONObject().put("runs", new JSONArray()
                .put(browse(artist, "artist-id", "MUSIC_PAGE_TYPE_ARTIST"))
                .put(browse("专辑", "album-id", "MUSIC_PAGE_TYPE_ALBUM")));
        return new JSONObject().put("playlistPanelVideoRenderer", new JSONObject()
                .put("videoId", id).put("title", text(title)).put("longBylineText", byline).put("lengthText", text("3:20"))
                .put("navigationEndpoint", new JSONObject().put("watchEndpoint", watch)));
    }

    private static JSONObject browse(String text, String id, String pageType) throws JSONException {
        JSONObject config = new JSONObject().put("browseEndpointContextMusicConfig", new JSONObject().put("pageType", pageType));
        JSONObject browse = new JSONObject().put("browseId", id).put("browseEndpointContextSupportedConfigs", config);
        return new JSONObject().put("text", text).put("navigationEndpoint", new JSONObject().put("browseEndpoint", browse));
    }

    private static JSONObject text(String text) throws JSONException {
        return new JSONObject().put("simpleText", text);
    }

    private static Result search(TestCatalog catalog, Direction direction) {
        return new AudioVideoSearch(catalog, () -> true).find(catalog.source.id(), catalog.source.type(),
                catalog.source.durationMs(), direction, null);
    }

    private static Recording row(String id, String title, String artist, String type, long durationMs) {
        List<Artist> artists = artist.isEmpty() ? List.of() : List.of(new Artist(artist, "artist-" + artist));
        return new Recording(id, title, artists, "", "", "", "", false, type, durationMs, true);
    }

    @Test
    public void publisherChannelCanDifferWithCorroboratedPlayerTitle() {
        Recording source = row(AUDIO, "Moon", "Nghệ sĩ", AUDIO_TYPE, 190_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, new Recording(FIRST, "Moon [Vietsub]", List.of(new Artist("Nghệ sĩ", "alternate")),
                "", "", "Publisher", "publisher-id", false, OFFICIAL_MUSIC_TYPE, 194_000, true));
        catalog.playback.put(FIRST, new Playback(true, new Recording(FIRST,
                "Nghệ sĩ — Moon [Lyrics]", List.of(), "", "", "Publisher", "publisher-id", false,
                OFFICIAL_MUSIC_TYPE, 195_000, true)));
        assertEquals(FIRST, search(catalog, Direction.VIDEO).videoId());
    }

    @Test
    public void shortenedTitleAndMissingCreditsReachPlayerAndCanBeConfirmedManually() {
        Recording source = row(AUDIO, "Moon Above The Harbor", "Artist", AUDIO_TYPE, 180_000);
        Recording item = row(FIRST, "Moon Above [Vietsub]", "", "", 201_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.YOUTUBE, item);
        catalog.playback.put(FIRST, new Playback(true, row(FIRST, "Moon Above", "", USER_MUSIC_TYPE, 201_000)));
        AudioVideoSearch search = new AudioVideoSearch(catalog, () -> true);
        assertNull(search.discover(AUDIO, AUDIO_TYPE, 180_000, Direction.VIDEO, null, null, null).videoId());
        assertEquals(List.of(FIRST), catalog.checked);
        assertEquals(1, search.choices().size());
        Result confirmed = search.confirmChoice(search.choices().get(0), Direction.VIDEO, catalog);
        assertEquals(FIRST, confirmed.videoId());
        assertNotNull(confirmed.evidence());
        assertTrue(confirmed.evidence().manual());
        assertEquals(confirmed.evidence(), new AudioVideoSearch(catalog, () -> true)
                .revalidateCache(Direction.VIDEO, List.of(confirmed.evidence()), ignored -> fail()));
    }

    @Test
    public void editedSearchNeverSelectsAutomaticallyAndDeniedPlayerRemovesCandidate() {
        Recording source = row(AUDIO, "Moon", "Artist", AUDIO_TYPE, 180_000);
        TestCatalog catalog = new TestCatalog(source);
        catalog.add(Source.MUSIC, row(FIRST, "Moon", "Artist", VIDEO_TYPE, 180_000),
                row(SECOND, "Moon", "", USER_MUSIC_TYPE, 184_000));
        catalog.playback.put(SECOND, new Playback(false, null));
        AudioVideoSearch search = new AudioVideoSearch(catalog, () -> true);
        assertNull(search.discover(AUDIO, AUDIO_TYPE, 180_000, Direction.VIDEO, null, null, "Moon Artist").videoId());
        assertEquals(List.of(FIRST), search.choices().stream().map(Recording::id).toList());
    }

    private static Recording withAlbum(Recording item) {
        return new Recording(item.id(), item.title(), item.artists(), "Album", "album",
                item.channel(), item.channelId(), item.verifiedChannel(), item.type(), item.durationMs(), item.musicCategory());
    }

    private static Recording actual(Recording item, long duration, String type) {
        return new Recording(item.id(), item.title(), List.of(), "", "", item.channel(), item.channelId(),
                false, type, duration, true);
    }

    private static class TestCatalog implements Catalog {
        final Recording source;
        List<Recording> counterparts = List.of();
        final Map<Source, List<Recording>> responses = new EnumMap<>(Source.class);
        final Map<String, Playback> playback = new HashMap<>();
        final List<Source> sources = new ArrayList<>();
        final List<String> checked = new ArrayList<>();
        IOException failure;
        IOException nativeFailure;
        IOException sourceFailure;
        IOException playbackFailure;
        final Map<Source, IOException> providerFailures = new EnumMap<>(Source.class);
        int sourceChecks;
        boolean badResponse;
        Runnable afterSearch = () -> {};

        TestCatalog(Recording source) {
            this.source = source;
        }

        void add(Source provider, Recording... items) {
            for (Recording item : items) {
                responses.computeIfAbsent(provider, key -> new ArrayList<>()).add(item);
                playback.putIfAbsent(item.id(), new Playback(true, item));
            }
        }

        @Override
        public Native nativeInfo(String videoId) throws IOException {
            if (nativeFailure != null) throw nativeFailure;
            return new Native(source, counterparts);
        }

        @Override
        public List<Recording> search(Source source, String query, Direction direction) throws IOException, JSONException {
            sources.add(source);
            if (providerFailures.containsKey(source)) throw providerFailures.get(source);
            if (failure != null) throw failure;
            if (badResponse) throw new JSONException("fixture");
            afterSearch.run();
            return responses.getOrDefault(source, List.of());
        }

        @Override
        public Playback playback(String videoId, boolean source) throws IOException {
            if (source) {
                sourceChecks++;
                if (sourceFailure != null) throw sourceFailure;
            } else {
                checked.add(videoId);
                if (playbackFailure != null) throw playbackFailure;
            }
            return playback.getOrDefault(videoId, new Playback(false, null));
        }
    }
}
