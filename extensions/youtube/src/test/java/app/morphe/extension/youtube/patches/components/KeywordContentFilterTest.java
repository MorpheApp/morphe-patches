/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.StringTrieSearch;

/**
 * Covers the channel-id fallback map read in {@code matchesChannelId}: cards that carry
 * no canonicalBaseUrl can only match by handle through that map.
 * The filter keeps these types private, so the test goes through reflection
 * (same approach as the music tests) instead of widening production visibility.
 */
public class KeywordContentFilterTest {

    private static Class<?> keywordMatchClass() throws Exception {
        return Class.forName(KeywordContentFilter.class.getName() + "$KeywordMatch");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> channels() throws Exception {
        Field field = KeywordContentFilter.class.getDeclaredField("channels");
        field.setAccessible(true);
        return (Map<String, Object>) field.get(null);
    }

    private static void putChannel(String channelId, String name, String handle) throws Exception {
        Class<?> channelClass = Class.forName(KeywordContentFilter.class.getName() + "$Channel");
        Constructor<?> constructor = channelClass.getDeclaredConstructor(String.class, String.class);
        constructor.setAccessible(true);
        channels().put(channelId, constructor.newInstance(name, handle));
    }

    private static Object newKeywordMatch() throws Exception {
        Constructor<?> constructor = keywordMatchClass().getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static boolean matchesChannelId(StringTrieSearch search, String channelId) throws Exception {
        Method method = KeywordContentFilter.class.getDeclaredMethod("matchesChannelId",
                StringTrieSearch.class, String.class, keywordMatchClass());
        method.setAccessible(true);
        return (Boolean) method.invoke(null, search, channelId, newKeywordMatch());
    }

    /**
     * Builds a search the same way {@code parseKeywords} does for plain phrases:
     * the folded phrase is the pattern, and only phrases starting with "@" may
     * match while a handle is being searched. ASCII inputs only, where factory
     * folding and plain lower-casing agree.
     */
    private static StringTrieSearch newSearch(String... phrases) {
        StringTrieSearch search = new StringTrieSearch();
        for (String phrase : phrases) {
            final boolean matchesHandles = phrase.startsWith("@");
            search.addPattern(phrase.toLowerCase(Locale.ROOT),
                    (textSearched, startIndex, matchLength, callbackParameter) -> {
                        try {
                            Field searchingHandle = keywordMatchClass().getDeclaredField("searchingHandle");
                            searchingHandle.setAccessible(true);
                            if (searchingHandle.getBoolean(callbackParameter) && !matchesHandles) {
                                return false;
                            }
                            Field keyword = keywordMatchClass().getDeclaredField("keyword");
                            keyword.setAccessible(true);
                            keyword.set(callbackParameter, phrase);
                            return true;
                        } catch (ReflectiveOperationException e) {
                            throw new AssertionError(e);
                        }
                    });
        }
        return search;
    }

    @Before
    public void clearChannelsBefore() throws Exception {
        channels().clear();
    }

    @After
    public void clearChannelsAfter() throws Exception {
        channels().clear();
    }

    @Test
    public void handleKeywordMatchesChannelFromMap() throws Exception {
        putChannel("UC1", "Vox", "@Vox");

        assertTrue(matchesChannelId(newSearch("@vox"), "UC1"));
        assertFalse(matchesChannelId(newSearch("@other"), "UC1"));
    }

    @Test
    public void plainKeywordMatchesNameButNotHandleOnly() throws Exception {
        putChannel("UC1", "Vox", "@Vox");
        putChannel("UC2", "Other Name", "@Vox");

        assertTrue(matchesChannelId(newSearch("vox"), "UC1"));
        assertFalse(matchesChannelId(newSearch("vox"), "UC2"));
        assertTrue(matchesChannelId(newSearch("@vox"), "UC2"));
    }

    @Test
    public void handleKeywordMatchesCanonicalHandleForm() throws Exception {
        // Channel recorded from a canonicalBaseUrl: empty name, handle is "/@handle".
        putChannel("UC3", "", "/@Vox");

        assertTrue(matchesChannelId(newSearch("@vox"), "UC3"));
    }

    @Test
    public void unknownChannelDoesNotMatch() throws Exception {
        assertFalse(matchesChannelId(newSearch("@vox"), "UC404"));
    }
}
