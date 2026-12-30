/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7316
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.youtube.patches.utils.ProtoNode;

public class CommentsReplyMenuItemTest {

    private static final int SHEET = 278463287;
    private static final int COMPOSER = 427222820;
    private static final int SERIAL = 170382688;
    private static final int DISMISS = 225399221;
    private static final int INNERTUBE = 169495254;
    private static final int DIALOG = 183321338;

    private static byte[] message(int field, byte[]... parts) throws IOException {
        return ProtoNode.encodeMessage(field, ProtoNode.concat(parts));
    }

    private static byte[] text(int field, String text) throws IOException {
        return ProtoNode.encodeString(field, text);
    }

    private static byte[] tap(byte[] command) throws IOException {
        return message(SERIAL,
                message(1, message(DISMISS, text(1, "dismiss"))),
                message(1, command));
    }

    private static byte[] listItem(String title, byte[] command) throws IOException {
        return message(3, message(1, message(168777401, message(5, message(413471385, message(1,
                message(489973921,
                        message(1, text(1, title)),
                        message(4, message(1, message(3, text(2, "yt_outline_experimental_share_black_24")))),
                        message(997,
                                message(1, text(999, "logging")),
                                message(2, text(1, title)),
                                message(3, message(3, tap(command)))))))))));
    }

    private static byte[] sheetOption(String title, byte[] command) throws IOException {
        return message(3, message(1, message(168777401, message(5, message(277166700, message(1,
                text(1, title),
                message(4, text(1, "yt_outline_share_black_24")),
                message(5, tap(command)),
                text(9, title),
                text(13, "id.ui.comments.menu.share.button")))))));
    }

    private static byte[] innertube(String value) throws IOException {
        return message(INNERTUBE, text(2, value));
    }

    private static byte[] composer() throws IOException {
        return message(COMPOSER, text(1, "composer"));
    }

    private static byte[] repliesPage() throws IOException {
        return message(INNERTUBE, message(138681778, message(9, message(2,
                text(1, "FEcomment_watch_replies_panel")))));
    }

    private static byte[] entity(byte[] replyCommand, byte[]... items) throws IOException {
        byte[] sheet = message(SHEET, items);
        return ProtoNode.concat(
                text(1, "key"),
                message(9, replyCommand),
                message(10, sheet),
                message(14, sheet),
                message(15, message(DIALOG,
                        text(1, "Discard?"),
                        message(5, message(SERIAL,
                                message(1, message(230793507, text(1, "close"))),
                                message(1, innertube("replies page")))))));
    }

    private static List<ProtoNode> menuItems(byte[] entity, int menuField) {
        List<ProtoNode> items = new ArrayList<>();
        for (ProtoNode node : ProtoNode.message(ProtoNode.parse(entity), menuField, SHEET)) {
            if (node.getFieldNumber() == 3) {
                items.add(node);
            }
        }
        return items;
    }

    private static void assertReplyItem(byte[] entity, String icon) {
        assertNotNull(entity);
        for (int menuField : new int[]{10, 14}) {
            List<ProtoNode> items = menuItems(entity, menuField);
            assertEquals(3, items.size());

            List<String> texts = ProtoNode.texts(items.get(0).children);
            assertEquals("Rispondi", texts.get(0));
            assertEquals(icon, texts.get(1));
            assertEquals(2, texts.stream().filter("Rispondi"::equals).count());
            assertTrue(texts.contains("dismiss"));
            assertTrue(texts.contains("composer"));
            assertEquals(menuField == 14, texts.contains("Discard?"));
            assertFalse(texts.contains("Condividi"));
            assertFalse(texts.contains("share"));
            assertFalse(texts.contains("replies page"));
            assertFalse(texts.contains("logging"));

            assertEquals("Condividi", ProtoNode.texts(items.get(1).children).get(0));
            assertEquals("Segnala", ProtoNode.texts(items.get(2).children).get(0));
        }
        // The dialog of the comment itself is not changed.
        assertTrue(ProtoNode.texts(ProtoNode.message(ProtoNode.parse(entity), 15)).contains("replies page"));
    }

    @Test
    public void addsReplyToListItems() throws IOException {
        assertReplyItem(CommentsReplyMenuItem.add(entity(composer(),
                listItem("Condividi", innertube("share")), listItem("Segnala", innertube("report"))),
                "Rispondi"), "yt_outline_experimental_text_bubble_black_24");
    }

    @Test
    public void addsReplyToSheetOptions() throws IOException {
        byte[] entity = CommentsReplyMenuItem.add(entity(composer(),
                sheetOption("Condividi", innertube("share")), sheetOption("Segnala", innertube("report"))),
                "Rispondi");
        assertReplyItem(entity, "yt_outline_message_bubble_right_black_24");
        assertTrue(ProtoNode.texts(menuItems(entity, 10).get(0).children)
                .contains("id.ui.comments.menu.reply.button"));
    }

    @Test
    public void addsReplyThatOpensRepliesPage() throws IOException {
        byte[] entity = CommentsReplyMenuItem.add(entity(repliesPage(),
                listItem("Condividi", innertube("share"))), "Rispondi");
        assertNotNull(entity);
        for (int menuField : new int[]{10, 14}) {
            List<String> texts = ProtoNode.texts(menuItems(entity, menuField).get(0).children);
            assertEquals("Rispondi", texts.get(0));
            assertTrue(texts.contains("FEcomment_watch_replies_panel"));
        }
    }

    @Test
    public void keepsMenuThatHasReply() throws IOException {
        assertNull(CommentsReplyMenuItem.add(entity(composer(),
                listItem("Rispondi", composer()), listItem("Condividi", innertube("share"))), "Rispondi"));
        assertNull(CommentsReplyMenuItem.add(entity(repliesPage(),
                listItem("Rispondi", repliesPage()), listItem("Condividi", innertube("share"))), "Rispondi"));
    }

    @Test
    public void keepsMenuOfCommentWithoutReplies() throws IOException {
        assertNull(CommentsReplyMenuItem.add(entity(innertube("sign in"),
                listItem("Condividi", innertube("share"))), "Rispondi"));
    }

    @Test
    public void keepsUnknownMenuItem() throws IOException {
        assertNull(CommentsReplyMenuItem.add(entity(composer(),
                message(3, text(1, "unknown"))), "Rispondi"));
    }
}
