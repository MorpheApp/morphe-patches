/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import app.morphe.extension.youtube.patches.utils.ProtoNode;
import org.junit.Test;
import static org.junit.Assert.*;

public class FeedPostTextExpansionTest {
    @Test public void fullModePreservesCompleteTextAndRemovesLimit() throws Exception {
        byte[] text = ProtoNode.concat(ProtoNode.encodeString(1, "Preview...Read more"),
                ProtoNode.encodeMessage(7, ProtoNode.encodeString(1, "Complete post text with enough characters to exceed the short post threshold and exercise the shelf layout.")),
                ProtoNode.encodeMessage(10, new byte[]{16, 3}), new byte[]{88, 1});
        byte[] card = ProtoNode.encodeMessage(263835042, ProtoNode.encodeMessage(4,
                ProtoNode.encodeMessage(1, ProtoNode.concat(
                        ProtoNode.encodeMessage(2, ProtoNode.encodeMessage(3, text)),
                        ProtoNode.encodeMessage(17, ProtoNode.encodeMessage(169495254,
                                ProtoNode.encodeMessage(48687626, ProtoNode.encodeString(2, "FEcommunity_page"))))))));
        byte[] prepared = FeedPostTextExpansion.prepare(card, false);
        assertArrayEquals(card, prepared);
        var root = ProtoNode.parse(FeedPostTextExpansion.prepare(card, true));
        var model = ProtoNode.message(root, 263835042, 4, 1, 2, 3);
        assertEquals(0, ProtoNode.field(model, 1).getPayload().length);
        assertEquals(Long.valueOf(1000), ProtoNode.field(ProtoNode.message(model, 10), 2).getVarint());
        assertEquals(Long.valueOf(0), ProtoNode.field(model, 11).getVarint());
    }
}
