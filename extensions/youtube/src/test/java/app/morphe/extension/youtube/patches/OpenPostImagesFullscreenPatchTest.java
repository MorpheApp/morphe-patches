/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.io.IOException;
import java.util.List;

import app.morphe.extension.youtube.patches.utils.ProtoNode;

public class OpenPostImagesFullscreenPatchTest {
    private static byte[] tap(String destination) throws IOException {
        byte[] browse = ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, destination));
        return ProtoNode.encodeMessage(30, ProtoNode.encodeMessage(169495254, browse));
    }

    @Test
    public void communityImageKeepsHeaderAndImageData() throws IOException {
        byte[] command = tap("FEcommunity_page");
        byte[] header = ProtoNode.encodeMessage(7, command);
        byte[] image = ProtoNode.encodeString(1, "https://yt3.ggpht.com/photo");
        byte[] post = ProtoNode.concat(header, ProtoNode.encodeMessage(2, ProtoNode.concat(image, command)));
        assertArrayEquals(ProtoNode.concat(header, ProtoNode.encodeMessage(2, image)),
                OpenPostImagesFullscreenPatch.rewriteImageCommands(post));
    }

    private static byte[] memberPost(byte[] image, byte[] comments) throws IOException {
        return ProtoNode.encodeMessage(1, ProtoNode.concat(ProtoNode.encodeMessage(2, image), comments));
    }

    @Test
    public void nestedShelfKeepsMemberPhotosSeparateAndPreservesNavigation() throws IOException {
        byte[] command = tap("FEcommunity_page");
        byte[] header = ProtoNode.encodeMessage(2, ProtoNode.concat(
                ProtoNode.encodeString(1, "Channel community"), command));
        byte[] first = ProtoNode.encodeString(1, "https://lh3.googleusercontent.com/first");
        byte[] second = ProtoNode.encodeString(1, "https://yt3.ggpht.com/second");
        byte[] firstComments = ProtoNode.encodeMessage(7, tap("comments-first"));
        byte[] secondComments = ProtoNode.encodeMessage(7, tap("comments-second"));
        byte[] other = memberPost(ProtoNode.concat(first, tap("FEother")), firstComments);

        byte[] shelf = ProtoNode.concat(header, ProtoNode.encodeMessage(36905, ProtoNode.concat(
                memberPost(ProtoNode.concat(first, command), firstComments),
                other,
                memberPost(ProtoNode.concat(second, command), secondComments))));
        byte[] expected = ProtoNode.concat(header, ProtoNode.encodeMessage(36905, ProtoNode.concat(
                memberPost(first, firstComments), other, memberPost(second, secondComments))));

        byte[] result = OpenPostImagesFullscreenPatch.rewriteImageCommands(shelf);
        assertArrayEquals(expected, result);
        assertSame(result, OpenPostImagesFullscreenPatch.rewriteImageCommands(result));
    }

    @Test
    public void carouselOnlyRemovesPostDestinations() throws IOException {
        byte[] image = ProtoNode.encodeString(1, "https://yt3.ggpht.com/photo");
        byte[] first = ProtoNode.encodeMessage(1, ProtoNode.concat(image, tap("FEcommunity_page")));
        byte[] second = ProtoNode.encodeMessage(1, ProtoNode.concat(image, tap("FEpost_home")));
        byte[] other = ProtoNode.encodeMessage(1, ProtoNode.concat(image, tap("FEother")));
        byte[] item = ProtoNode.encodeMessage(1, image);
        assertArrayEquals(ProtoNode.encodeMessage(9, ProtoNode.concat(item, item, other)),
                OpenPostImagesFullscreenPatch.rewriteImageCommands(
                        ProtoNode.encodeMessage(9, ProtoNode.concat(first, second, other))));
    }

    @Test
    public void nestedCommunityShelfPhotoOpensFullscreenWithoutRemovingHeader() throws IOException {
        byte[] browse = ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, "FEcommunity_page"));
        byte[] command = ProtoNode.encodeMessage(7, ProtoNode.encodeMessage(169495254, browse));
        byte[] photo = ProtoNode.encodeMessage(15, ProtoNode.encodeMessage(1,
                ProtoNode.encodeMessage(2, ProtoNode.encodeString(1,
                        "https://lh3.googleusercontent.com/member-photo"))));
        byte[] member = ProtoNode.encodeMessage(15, ProtoNode.concat(command, photo));
        byte[] header = ProtoNode.encodeMessage(3, tap("FEcommunity_page"));
        byte[] input = ProtoNode.concat(header, member);
        var rewritten = ProtoNode.parse(OpenPostImagesFullscreenPatch.rewriteImageCommands(input));
        org.junit.Assert.assertEquals("FEcommunity_page", ProtoNode.field(
                ProtoNode.message(rewritten, 3, 30, 169495254, 48687626), 2).decodeText());
        org.junit.Assert.assertTrue(rewrittenBrowseId(rewritten, 15, 7).startsWith("morphe_nested_image_"));
    }

    private static String rewrittenBrowseId(List<ProtoNode> root, int... path) {
        var command = ProtoNode.message(root, path);
        var id = ProtoNode.field(ProtoNode.message(command, 169495254, 48687626), 2);
        return id == null ? null : id.decodeText();
    }

    @Test
    public void nestedPhotoRoutesToViewerAndPreservesOtherActions() throws IOException {
        byte[] browse = ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, "FEcommunity_page"));
        byte[] command = ProtoNode.encodeMessage(7, ProtoNode.encodeMessage(169495254, browse));
        byte[] image = ProtoNode.encodeMessage(1, ProtoNode.encodeMessage(2,
                ProtoNode.encodeString(1, "https://lh3.googleusercontent.com/member-photo")));
        byte[] member = ProtoNode.encodeMessage(15, ProtoNode.concat(command, ProtoNode.encodeMessage(15, image)));
        var root = ProtoNode.parse(member);
        org.junit.Assert.assertTrue(OpenPostImagesFullscreenPatch.replaceNestedShelfCommands(
                ProtoNode.findMessages(root, 15, 7)));
        var rewritten = ProtoNode.parse(ProtoNode.write(root));
        String key = rewrittenBrowseId(rewritten, 15, 7);
        org.junit.Assert.assertTrue(key.startsWith("morphe_nested_image_"));
        org.junit.Assert.assertEquals("https://lh3.googleusercontent.com/member-photo",
                ProtoNode.field(ProtoNode.message(rewritten, 15, 15, 1, 2), 1).decodeText());
    }

    @Test
    public void nestedImageContainerUsesItsOwnPhoto() throws IOException {
        byte[] browse = ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, "FEcommunity_page"));
        byte[] command = ProtoNode.encodeMessage(3, ProtoNode.encodeMessage(169495254, browse));
        byte[] image = ProtoNode.encodeMessage(1, ProtoNode.encodeMessage(2,
                ProtoNode.encodeString(1, "https://lh3.googleusercontent.com/post-image")));
        byte[] item = ProtoNode.encodeMessage(1, ProtoNode.concat(command,
                ProtoNode.encodeMessage(15, ProtoNode.encodeMessage(15, image))));
        byte[] input = ProtoNode.encodeMessage(4, ProtoNode.encodeMessage(1,
                ProtoNode.encodeMessage(2, item)));
        var root = ProtoNode.parse(input);
        org.junit.Assert.assertTrue(OpenPostImagesFullscreenPatch.replaceNestedShelfCommands(
                ProtoNode.findMessages(root, 4, 1, 2, 1, 3)));
        var rewritten = ProtoNode.parse(ProtoNode.write(root));
        org.junit.Assert.assertTrue(rewrittenBrowseId(rewritten, 4, 1, 2, 1, 3).startsWith("morphe_nested_image_"));
    }

    @Test
    public void nestedCommunityNavigationWithoutSiblingPhotoIsPreserved() throws IOException {
        byte[] command = ProtoNode.encodeMessage(7, tap("FEcommunity_page"));
        byte[] member = ProtoNode.encodeMessage(15, command);
        byte[] unrelatedPhoto = ProtoNode.encodeString(1, "https://lh3.googleusercontent.com/elsewhere");
        byte[] input = ProtoNode.concat(member, ProtoNode.encodeMessage(99, unrelatedPhoto));
        assertSame(input, OpenPostImagesFullscreenPatch.rewriteImageCommands(input));
    }

    @Test
    public void ignoresNonImageAndPartialMatches() throws IOException {
        byte[] post = ProtoNode.concat(ProtoNode.encodeMessage(7, tap("FEcommunity_page")),
                ProtoNode.encodeMessage(2, tap("FEcommunity_page_other")));
        assertSame(post, OpenPostImagesFullscreenPatch.rewriteImageCommands(post));

        byte[] photo = ProtoNode.encodeString(1, "https://yt3.ggpht.com/photo");
        byte[] partial = ProtoNode.encodeMessage(2, ProtoNode.concat(photo, tap("FEcommunity_page_other")));
        assertSame(partial, OpenPostImagesFullscreenPatch.rewriteImageCommands(partial));

        // An image URL in navigation metadata is not the source of a post image.
        byte[] browse = ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, "FEcommunity_page"));
        byte[] command = ProtoNode.encodeMessage(30, ProtoNode.concat(
                ProtoNode.encodeMessage(169495254, browse), ProtoNode.encodeMessage(7, photo)));
        byte[] header = ProtoNode.encodeMessage(2, ProtoNode.concat(
                ProtoNode.encodeString(1, "Channel community"), command));
        assertSame(header, OpenPostImagesFullscreenPatch.rewriteImageCommands(header));
    }

    @Test
    public void disablesOnlyNestedCardCommunityAction() throws IOException {
        byte[] browse = ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, "FEcommunity_page"));
        byte[] endpoint = ProtoNode.encodeMessage(169495254, browse);
        byte[] frame = ProtoNode.encodeMessage(17, endpoint);
        byte[] title = ProtoNode.encodeMessage(19, endpoint);
        byte[] other = ProtoNode.encodeMessage(17, ProtoNode.encodeMessage(169495254,
                ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, "FEother"))));
        byte[] model = ProtoNode.encodeMessage(263835042, ProtoNode.encodeMessage(4,
                ProtoNode.encodeMessage(1, ProtoNode.concat(frame, title))));
        byte[] input = ProtoNode.concat(model, other);
        byte[] expected = ProtoNode.concat(ProtoNode.encodeMessage(263835042, ProtoNode.encodeMessage(4,
                ProtoNode.encodeMessage(1, title))), other);
        assertArrayEquals(expected, OpenPostImagesFullscreenPatch.rewriteCommands(input, false, true));
        assertSame(input, OpenPostImagesFullscreenPatch.rewriteCommands(input, false, false));
    }
    @Test
    public void multiImageShelfRoutesContainerToGallery() throws Exception {
        byte[] browse = ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, "FEcommunity_page"));
        byte[] command = ProtoNode.encodeMessage(7, ProtoNode.encodeMessage(169495254, browse));
        byte[] first = ProtoNode.encodeMessage(2, ProtoNode.encodeString(1, "https://yt3.ggpht.com/first"));
        byte[] second = ProtoNode.encodeMessage(2, ProtoNode.encodeString(1, "https://yt3.ggpht.com/second"));
        byte[] item1 = ProtoNode.encodeMessage(2, ProtoNode.encodeMessage(1, ProtoNode.encodeMessage(1, first)));
        byte[] item2 = ProtoNode.encodeMessage(2, ProtoNode.encodeMessage(1, ProtoNode.encodeMessage(1, second)));
        byte[] input = ProtoNode.encodeMessage(15, ProtoNode.concat(command, item1, item2));
        byte[] frame = ProtoNode.encodeMessage(17, ProtoNode.encodeMessage(169495254, browse));
        byte[] card = ProtoNode.encodeMessage(263835042, ProtoNode.encodeMessage(4,
                ProtoNode.encodeMessage(1, ProtoNode.concat(input, frame))));
        var root = ProtoNode.parse(card);
        org.junit.Assert.assertTrue(OpenPostImagesFullscreenPatch.replaceNestedShelfCommands(
                ProtoNode.findMessages(root, 15, 7)));
        var rewritten = ProtoNode.parse(ProtoNode.write(root));
        org.junit.Assert.assertTrue(ProtoNode.findMessages(rewritten, 263835042, 4, 1, 17).isEmpty());
        String key = rewrittenBrowseId(rewritten, 263835042, 4, 1, 15, 7);
        var mapField = OpenPostImagesFullscreenPatch.class.getDeclaredField("NESTED_IMAGES");
        mapField.setAccessible(true);
        Object selection = ((java.util.Map<?, ?>) mapField.get(null)).get(key);
        var urls = selection.getClass().getDeclaredMethod("urls");
        urls.setAccessible(true);
        org.junit.Assert.assertEquals(List.of("https://yt3.ggpht.com/first",
                "https://yt3.ggpht.com/second"), urls.invoke(selection));
    }
}
