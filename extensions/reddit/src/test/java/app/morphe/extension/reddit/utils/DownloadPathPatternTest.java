/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.os.Environment;

import org.junit.BeforeClass;
import org.junit.Test;

import java.time.LocalDateTime;

import app.morphe.extension.reddit.utils.DownloadPathPattern.Expanded;
import app.morphe.extension.reddit.utils.DownloadPathPattern.Values;

public class DownloadPathPatternTest {

    private static final LocalDateTime TIME = LocalDateTime.of(2026, 3, 9, 7, 5, 1);

    @BeforeClass
    public static void setFolderNames() {
        // Not final in Android, and null in the mockable android.jar.
        Environment.DIRECTORY_DOWNLOADS = "Download";
        Environment.DIRECTORY_PICTURES = "Pictures";
        Environment.DIRECTORY_DCIM = "DCIM";
    }

    private static Values values(int index) {
        return new Values("me", "aww", "someone", "1abcde", "My cat", index, "image", "cat", TIME);
    }

    private static void assertExpanded(String subfolder, String fileName, String pattern, Values values) {
        assertEquals(new Expanded(subfolder, fileName), DownloadPathPattern.expand(pattern, values));
    }

    @Test
    public void allTokensAreReplaced() {
        assertExpanded("me/aww", "someone 1abcde My cat 2 image cat 20260309 070501",
                "{account}/{subreddit}/{author} {postid} {title} {index} {type} {original} {date} {time}", values(2));
    }

    @Test
    public void indexOfASingleImageIsLeftOutWithItsSeparator() {
        assertExpanded("", "1abcde", "{postid}_{index}", values(1));
        assertExpanded("", "1abcde", "{index}-{postid}", values(0));
        assertExpanded("", "1abcde_3", "{postid}_{index}", values(3));
        assertExpanded("", "", "{index}", values(1));
    }

    @Test
    public void unknownValuesAreNamed() {
        Values unknown = new Values(null, "", null, null, null, 1, null, null, TIME);
        assertExpanded("unknown", "unknown-unknown", "{subreddit}/{author}-{postid}", unknown);
    }

    @Test
    public void valuesDoNotAddFolders() {
        Values slashes = new Values(null, "a/b", "../c", null, null, 1, null, null, TIME);
        assertExpanded("a_b", ".._c", "{subreddit}/{author}", slashes);
    }

    private static Values titled(String title) {
        return new Values("me", "aww", "someone", "1abcde", title, 1, "image", "cat", TIME);
    }

    @Test
    public void titleIsOneFolder() {
        assertExpanded("aww/Cats_dogs_ which one_", "", "{subreddit}/{title}/", titled("Cats/dogs: which one?"));
        assertExpanded("unknown", "", "{title}/", titled(null));
    }

    @Test
    public void tokensInATitleAreKept() {
        assertExpanded("", "What is {date}", "{title}", titled("What is {date}"));
    }

    @Test
    public void titlesDoNotStartOrEndWithADot() {
        assertExpanded("and then this", "", "{title}/", titled("...and then this"));
        assertExpanded("Wait for it", "", "{title}/", titled("Wait for it..."));
        assertExpanded("", "unknown", "{title}", titled("..."));
    }

    @Test
    public void longTitlesAreShortened() {
        assertExpanded("", "a".repeat(60), "{title}", titled("a".repeat(300)));
        assertExpanded("", "a".repeat(59), "{title}", titled("a".repeat(59) + "😀 cat"));
        assertExpanded("", "a".repeat(59), "{title}", titled("a".repeat(59) + " cat"));
    }

    @Test
    public void namesFitInTheByteLimitOfFileSystems() {
        // The title is shortened, and the tokens around it are kept.
        Values japanese = new Values("me", "aww", "a".repeat(50), "1abcde", "猫".repeat(100), 2, "image", "cat", TIME);
        assertExpanded("", "a".repeat(50) + " " + "猫".repeat(49) + " 2", "{author} {title} {index}", japanese);

        // Each folder has its own limit.
        assertExpanded("猫".repeat(60), "猫".repeat(60), "{title}/{title}", japanese);

        // A repeated title, and names without a title.
        assertExpanded("", "猫".repeat(66), "{title}{title}", japanese);
        assertExpanded("", "b".repeat(200), "b".repeat(300), japanese);
    }

    @Test
    public void invalidFoldersAndCharactersAreRemoved() {
        assertExpanded("a/b_c", "d_e_", "/a//./../ b:c /d*e?", values(1));
        assertExpanded("a", "", "a/..", values(1));
        assertExpanded("a", "", "a/", values(1));
    }

    @Test
    public void redditFileName() {
        assertEquals("RDT_20260309_070501", DownloadPathPattern.getRedditFileName(TIME));
    }

    @Test
    public void folderIsInARootFolder() {
        assertEquals("Download", DownloadPathPattern.normalizeFolder("/download/"));
        assertEquals("Pictures/Reddit/cats", DownloadPathPattern.normalizeFolder("pictures//Reddit/./cats"));
        assertEquals("DCIM/a_b", DownloadPathPattern.normalizeFolder("dcim/a:b"));
        assertNull(DownloadPathPattern.normalizeFolder("Music/Reddit"));
        assertNull(DownloadPathPattern.normalizeFolder("Download/../Music"));
        assertNull(DownloadPathPattern.normalizeFolder(" / "));
    }
}
