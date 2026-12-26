/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.youtube.patches.utils.ProtoNode;

public class CommunityShelfPostsPatchTest {
    private static final String FIRST_IMAGE = "https://yt3.ggpht.com/first=s640-rw-nd-v1";
    private static final String SECOND_IMAGE = "https://yt3.ggpht.com/second=s640-rw-nd-v1";

    private final List<String> texts = new ArrayList<>();

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    /**
     * Encodes a message with the payload at the end of the path.
     */
    private static byte[] nested(byte[] payload, int... path) throws IOException {
        for (int i = path.length - 1; i >= 0; i--) {
            payload = ProtoNode.encodeMessage(path[i], payload);
        }
        return payload;
    }

    /**
     * @param postTap The field added to the command, empty if none.
     */
    private static byte[] command(int field, String browseId, byte[] postTap) throws IOException {
        byte[] browse = nested(ProtoNode.encodeString(2, browseId), 48687626);
        return nested(ProtoNode.concat(browse, postTap), field, 169495254);
    }

    private static byte[] postTap(boolean ofImages, boolean disableNavigation, String... imageUrls) throws IOException {
        return ProtoNode.encodeMessage(500_000_001, ProtoNode.encode(output -> {
            for (String url : imageUrls) {
                output.writeString(1, url);
            }
            output.writeBool(2, ofImages);
            output.writeBool(3, disableNavigation);
        }));
    }

    private static byte[] images(byte[] imagesCommand, String... urls) throws IOException {
        byte[] images = new byte[0];
        for (String url : urls) {
            images = ProtoNode.concat(images, nested(ProtoNode.encodeString(1, url), 2, 1, 1, 2));
        }
        return nested(ProtoNode.concat(images, imagesCommand), 1, 15);
    }

    private static byte[] post(String text, byte[] images, byte[] postCommand) throws IOException {
        return nested(ProtoNode.concat(
                nested(ProtoNode.encodeString(1, "https://yt3.ggpht.com/avatar=s88-c-k-c0x00ffffff-no-rj"), 1),
                nested(ProtoNode.concat(images, nested(ProtoNode.encodeString(1, text), 3, 7)), 2),
                postCommand
        ), 263835042, 4, 1);
    }

    private byte[] changePosts(byte[] shelf, boolean openImages, boolean disableNavigation) throws IOException {
        texts.clear();
        return CommunityShelfPostsPatch.PostData.changePosts(shelf, openImages, disableNavigation, texts::add);
    }

    @Test
    public void addsImagesOfEachPostToItsCommands() throws IOException {
        byte[] none = new byte[0];
        byte[] shelf = ProtoNode.concat(
                command(19, "FEcommunity_page", none),
                post("First text\nof a post", images(command(7, "FEcommunity_page", none), FIRST_IMAGE, SECOND_IMAGE),
                        command(17, "FEcommunity_page", none)),
                post("Second text of a post", images(none, SECOND_IMAGE), command(17, "FEcommunity_page", none)),
                post("Post without images", none, command(17, "FEcommunity_page", none)));
        byte[] expected = ProtoNode.concat(
                command(19, "FEcommunity_page", none),
                post("First text\nof a post", images(command(7, "FEcommunity_page",
                                postTap(true, false, FIRST_IMAGE, SECOND_IMAGE)), FIRST_IMAGE, SECOND_IMAGE),
                        command(17, "FEcommunity_page", postTap(false, false, FIRST_IMAGE, SECOND_IMAGE))),
                post("Second text of a post", images(none, SECOND_IMAGE),
                        command(17, "FEcommunity_page", postTap(false, false, SECOND_IMAGE))),
                post("Post without images", none, command(17, "FEcommunity_page", none)));

        assertArrayEquals(expected, changePosts(shelf, true, false));
        assertEquals(List.of("First text\nof a post", "Second text of a post", "Post without images"), texts);
    }

    @Test
    public void disablesNavigationWithoutOpeningImages() throws IOException {
        byte[] none = new byte[0];
        byte[] shelf = ProtoNode.concat(
                command(19, "FEcommunity_page", none),
                post("Text of a post", images(none, FIRST_IMAGE), command(17, "FEcommunity_page", none)));
        byte[] expected = ProtoNode.concat(
                command(19, "FEcommunity_page", none),
                post("Text of a post", images(none, FIRST_IMAGE),
                        command(17, "FEcommunity_page", postTap(false, true))));

        assertArrayEquals(expected, changePosts(shelf, false, true));
    }

    @Test
    public void doesNotChangeCommandsIfSettingsAreOff() throws IOException {
        byte[] shelf = post("Text of a post", images(new byte[0], FIRST_IMAGE),
                command(17, "FEcommunity_page", new byte[0]));

        assertSame(shelf, changePosts(shelf, false, false));
        assertEquals(List.of("Text of a post"), texts);
    }

    @Test
    public void ignoresPostsThatDoNotOpenCommunity() throws IOException {
        byte[] shelf = post("Text of a post", images(new byte[0], FIRST_IMAGE),
                command(17, "FEpost_detail", new byte[0]));

        assertSame(shelf, changePosts(shelf, true, true));
        assertEquals(List.of(), texts);
    }
}
