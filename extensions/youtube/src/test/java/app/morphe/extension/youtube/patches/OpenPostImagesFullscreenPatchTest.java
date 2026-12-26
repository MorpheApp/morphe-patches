/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertSame;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.youtube.patches.utils.ProtoNode;

public class OpenPostImagesFullscreenPatchTest {
    private static final byte[] IMAGE;
    private static final byte[] AVATAR;

    static {
        try {
            IMAGE = ProtoNode.encodeString(1, "https://yt3.ggpht.com/image=s640-rw-nd-v1");
            AVATAR = ProtoNode.encodeString(1, "https://yt3.ggpht.com/avatar=s88-c-k-c0x00ffffff-no-rj");
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    private static byte[] command(String browseId) throws IOException {
        byte[] browse = ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, browseId));
        return ProtoNode.encodeMessage(30, ProtoNode.encodeMessage(169495254, browse));
    }

    /**
     * @return A post with one image, and with a button after the image that runs the same command.
     */
    private static byte[] post(byte[] image, String browseId) throws IOException {
        return ProtoNode.concat(
                ProtoNode.encodeMessage(2, image),
                ProtoNode.encodeMessage(7, command(browseId)));
    }

    @Test
    public void removesOnlyImageCommands() throws IOException {
        for (String browseId : new String[]{"FEpost_home", "FEcommunity_page"}) {
            byte[] post = post(ProtoNode.concat(IMAGE, command(browseId)), browseId);
            assertArrayEquals(post(IMAGE, browseId), OpenPostImagesFullscreenPatch.openImagesInFullscreen(post));
        }
    }

    @Test
    public void keepsCommandsOfOtherPages() throws IOException {
        byte[] post = post(ProtoNode.concat(IMAGE, command("FEcommunity_page_other")), "FEpost_home");
        assertSame(post, OpenPostImagesFullscreenPatch.openImagesInFullscreen(post));
    }

    @Test
    public void keepsCommandOfCommunityTitle() throws IOException {
        byte[] title = post(ProtoNode.concat(AVATAR, command("FEcommunity_page")), "FEcommunity_page");
        assertSame(title, OpenPostImagesFullscreenPatch.openImagesInFullscreen(title));
    }
}
