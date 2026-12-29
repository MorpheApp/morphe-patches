/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6943
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.utils.LyricsCrypto;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

public class NetEaseProviderTest {

    private static final TrackInfo TRACK = new TrackInfo("Blue Sky", "Some Artist", "", 200);
    private static final String LOGIN = "/eapi/register/anonimous";
    private static final String LOGGED_IN_SEARCH = "/eapi/search/song/list/page";
    private static final String SEARCH = "/api/cloudsearch/pc";
    private static final String LYRICS = "/eapi/song/lyric/v1";
    private static final String EAPI_KEY = "e82ckenh8dichen8";
    private static final String REFUSED = "{\"code\":400}";

    /** What the server answers each path with. A connection to any other path fails. */
    private final Map<String, String> answers = new HashMap<>(Map.of(
            LOGIN, REFUSED,
            LOGGED_IN_SEARCH, REFUSED,
            SEARCH, "{\"code\":200,\"result\":{\"songs\":[{\"id\":1,\"name\":\"Blue Sky\","
                    + "\"ar\":[{\"name\":\"Some Artist\"}],\"dt\":200000}]}}",
            LYRICS, "{\"code\":200,\"lrc\":{\"lyric\":\"[00:01.00]Look up\"}}"));
    /** The HTTP status of the paths that do not answer with a success. */
    private final Map<String, Integer> errorCodes = new HashMap<>();
    private final List<String> requests = new ArrayList<>();

    @Before
    public void setUp() throws Exception {
        LyricsTestEnv.bootstrap();
        resetSession();
        Requester.setConnectionProvider(this::openConnection);
    }

    @After
    public void tearDown() throws Exception {
        Requester.setConnectionProvider(null);
        resetSession();
    }

    @Test
    public void refusedLoginIsNotRepeated() throws Exception {
        assertLyricsAreFoundBy(LOGIN, SEARCH, LYRICS);
        assertLyricsAreFoundBy(SEARCH, LYRICS);
    }

    @Test
    public void loginIsNotRepeatedAfterAnHttpError() throws Exception {
        errorCodes.put(LOGIN, 503);
        assertLyricsAreFoundBy(LOGIN, SEARCH, LYRICS);
        assertLyricsAreFoundBy(SEARCH, LYRICS);
    }

    @Test
    public void failedLoggedInSearchFallsBackToTheOtherSearch() throws Exception {
        answers.put(LOGIN, "{\"code\":200}");
        errorCodes.put(LOGGED_IN_SEARCH, 503);
        assertLyricsAreFoundBy(LOGIN, LOGGED_IN_SEARCH, SEARCH, LYRICS);

        errorCodes.put(SEARCH, 503);
        assertThrows(IOException.class, () -> new NetEaseProvider().fetch(TRACK));
    }

    @Test
    public void loginIsRepeatedAfterAConnectionError() throws Exception {
        answers.remove(LOGIN);
        assertLyricsAreFoundBy(LOGIN, SEARCH, LOGIN, LYRICS);

        answers.put(LOGIN, "{\"code\":200}");
        assertLyricsAreFoundBy(LOGIN, LOGGED_IN_SEARCH, SEARCH, LYRICS);
    }

    @Test
    public void loggedInSearchIsUsedIfItIsNotRefused() throws Exception {
        answers.put(LOGIN, "{\"code\":200}");
        answers.put(LOGGED_IN_SEARCH, "{\"code\":200,\"data\":{\"resources\":[{\"baseInfo\":{\"simpleSongData\":"
                + "{\"id\":1,\"name\":\"Blue Sky\",\"ar\":[{\"name\":\"Some Artist\"}],\"dt\":200000}}}]}}");
        assertLyricsAreFoundBy(LOGIN, LOGGED_IN_SEARCH, LYRICS);
        assertLyricsAreFoundBy(LOGGED_IN_SEARCH, LYRICS);
    }

    @Test
    public void loginIsRepeatedAfterTheSessionExpired() throws Exception {
        answers.put(LOGIN, "{\"code\":200}");
        String lyrics = answers.put(LYRICS, "{\"code\":301}");
        assertThrows(IOException.class, () -> new NetEaseProvider().fetch(TRACK));

        answers.put(LYRICS, lyrics);
        assertLyricsAreFoundBy(LOGIN, LOGGED_IN_SEARCH, SEARCH, LYRICS);
    }

    private void assertLyricsAreFoundBy(String... paths) throws Exception {
        requests.clear();
        LyricsProvider.FetchResult result = new NetEaseProvider().fetch(TRACK);
        assertEquals(List.of(paths), requests);
        assertNotNull(result);
        assertEquals("Look up", result.lyrics().lines().get(0).text());
    }

    /** The session is shared by all lookups. */
    private static void resetSession() throws Exception {
        setStatic("initialized", false);
        setStatic("nextLoginTime", 0L);
    }

    private static void setStatic(String name, Object value) throws Exception {
        Field field = NetEaseProvider.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    private HttpURLConnection openConnection(URL url) throws IOException {
        String path = url.getPath();
        requests.add(path);
        String answer = answers.get(path);
        if (answer == null) {
            throw new IOException("offline");
        }
        Integer errorCode = errorCodes.get(path);
        if (errorCode != null) {
            return new FakeHttpConnection(url, errorCode, "");
        }
        return new FakeHttpConnection(url, Requester.HTTP_STATUS_CODE_SUCCESS, path.startsWith("/eapi/")
                ? LyricsCrypto.hexToBytes(LyricsCrypto.aesEcbPkcs5EncryptHex(answer, EAPI_KEY))
                : answer.getBytes(StandardCharsets.UTF_8));
    }
}
