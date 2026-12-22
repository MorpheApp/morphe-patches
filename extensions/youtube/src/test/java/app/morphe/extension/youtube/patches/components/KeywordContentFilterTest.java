/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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
import app.morphe.extension.youtube.innertube.ElementTexts.AttributedText;
import app.morphe.extension.youtube.innertube.ElementTexts.AvatarViewModel;
import app.morphe.extension.youtube.innertube.ElementTexts.ComponentType;
import app.morphe.extension.youtube.innertube.ElementTexts.Element;
import app.morphe.extension.youtube.innertube.ElementTexts.ElementModel;
import app.morphe.extension.youtube.innertube.ElementTexts.ElementType;
import app.morphe.extension.youtube.innertube.ElementTexts.ShortsLockupAvatar;
import app.morphe.extension.youtube.innertube.ElementTexts.ShortsLockupMetadata;
import app.morphe.extension.youtube.innertube.ElementTexts.ShortsLockupTitle;
import app.morphe.extension.youtube.innertube.ElementTexts.ShortsLockupViewModel;
import app.morphe.extension.youtube.innertube.ElementTexts.ShortsVideoCellModel;

/**
 * Covers the channel-id fallback map read in {@code matchesChannelId}: cards that carry
 * no canonicalBaseUrl can only match by handle through that map.
 * The filter keeps these types private, so the test goes through reflection
 * (same approach as the music tests) instead of widening production visibility.
 */
public class KeywordContentFilterTest {

    private static final Class<?> KEYWORD_MATCH_CLASS;
    private static final Field SEARCHING_HANDLE_FIELD;
    private static final Field KEYWORD_FIELD;

    static {
        try {
            KEYWORD_MATCH_CLASS = Class.forName(KeywordContentFilter.class.getName() + "$KeywordMatch");
            SEARCHING_HANDLE_FIELD = KEYWORD_MATCH_CLASS.getDeclaredField("searchingHandle");
            SEARCHING_HANDLE_FIELD.setAccessible(true);
            KEYWORD_FIELD = KEYWORD_MATCH_CLASS.getDeclaredField("keyword");
            KEYWORD_FIELD.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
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
        Constructor<?> constructor = KEYWORD_MATCH_CLASS.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static boolean matchesChannelId(StringTrieSearch search, String channelId) throws Exception {
        Method method = KeywordContentFilter.class.getDeclaredMethod("matchesChannelId",
                StringTrieSearch.class, String.class, KEYWORD_MATCH_CLASS);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, search, channelId, newKeywordMatch());
    }

    private static boolean matchesShownTexts(StringTrieSearch search, ElementModel model) throws Exception {
        Method method = KeywordContentFilter.class.getDeclaredMethod("matchesShownTexts",
                StringTrieSearch.class, ElementModel.class, KEYWORD_MATCH_CLASS);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, search, model, newKeywordMatch());
    }

    private static Element renderNextShortsCell(String title, String channelName) {
        ShortsLockupViewModel shorts = ShortsLockupViewModel.newBuilder()
                .setTitle(ShortsLockupTitle.newBuilder()
                        .setText(AttributedText.newBuilder().setContent(title)))
                .setMetadata(ShortsLockupMetadata.newBuilder()
                        .setChannelName(AttributedText.newBuilder().setContent(channelName))
                        .setAvatar(ShortsLockupAvatar.newBuilder()
                                .setAvatarViewModel(AvatarViewModel.getDefaultInstance())))
                .build();
        ElementModel model = ElementModel.newBuilder()
                .setShortsVideoCellModel(ShortsVideoCellModel.newBuilder().setData(shorts))
                .build();
        return Element.newBuilder()
                .setType(ElementType.newBuilder()
                        .setComponentType(ComponentType.newBuilder().setModel(model)))
                .build();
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
                            if (SEARCHING_HANDLE_FIELD.getBoolean(callbackParameter) && !matchesHandles) {
                                return false;
                            }
                            KEYWORD_FIELD.set(callbackParameter, phrase);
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
    public void renderNextShortsCellMatchesTitle() throws Exception {
        ElementModel model = KeywordContentFilter.findModel(renderNextShortsCell("Ender pearls", "CEKSA"));

        assertNotNull(model);
        assertTrue(matchesShownTexts(newSearch("pearls"), model));
    }

    @Test
    public void renderNextShortsCellMatchesChannelName() throws Exception {
        ElementModel model = KeywordContentFilter.findModel(renderNextShortsCell("Ender pearls", "CEKSA"));

        assertNotNull(model);
        assertTrue(matchesShownTexts(newSearch("ceksa"), model));
    }

    @Test
    public void renderNextShortsCellWithoutKeywordIsKept() throws Exception {
        ElementModel model = KeywordContentFilter.findModel(renderNextShortsCell("Ender pearls", "CEKSA"));

        assertNotNull(model);
        assertFalse(matchesShownTexts(newSearch("zzz"), model));
    }

    @Test
    public void renderNextShortsCellMatchesKeywordInOtherCase() throws Exception {
        ElementModel model = KeywordContentFilter.findModel(renderNextShortsCell("TikTok Vs Reality", "Sticky"));

        assertNotNull(model);
        assertTrue(matchesShownTexts(newSearch("tiktok"), model));
    }

    @Test
    public void renderNextShortsCellMatchesAnyOfSeveralKeywords() throws Exception {
        ElementModel model = KeywordContentFilter.findModel(renderNextShortsCell("Ender pearls", "CEKSA"));

        assertNotNull(model);
        assertTrue(matchesShownTexts(newSearch("zzz", "pearls"), model));
    }

    @Test
    public void renderNextShortsCellWithEmptyTextsIsKept() throws Exception {
        ElementModel model = KeywordContentFilter.findModel(renderNextShortsCell("", ""));

        assertNotNull(model);
        assertFalse(matchesShownTexts(newSearch("pearls"), model));
    }

    @Test
    public void renderNextShortsCellIsKeptByHandleKeyword() throws Exception {
        ElementModel model = KeywordContentFilter.findModel(renderNextShortsCell("Ender pearls", "CEKSA"));

        assertNotNull(model);
        assertFalse(matchesShownTexts(newSearch("@ceksa"), model));
    }

    @Test
    public void unknownChannelDoesNotMatch() throws Exception {
        assertFalse(matchesChannelId(newSearch("@vox"), "UC404"));
    }
}
