package app.morphe.extension.youtube.patches.components;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CommentSearchTargetTest {
    @Test
    public void samePanelAndVideoAcceptsDialogResult() {
        Object occurrence = new Object();
        assertTrue(new CommentSearchTarget(occurrence, "video")
                .matches(new CommentSearchTarget(occurrence, "video")));
    }

    @Test
    public void reusedPanelIdDoesNotAcceptOldDialogResult() {
        Object oldPanel = new String("comment-replies-item-section");
        Object newPanel = new String("comment-replies-item-section");
        assertFalse(new CommentSearchTarget(oldPanel, "video")
                .matches(new CommentSearchTarget(newPanel, "video")));
    }

    @Test
    public void differentVideoOrClosedPanelRejectsResult() {
        Object occurrence = new Object();
        CommentSearchTarget target = new CommentSearchTarget(occurrence, "first");
        assertFalse(target.matches(new CommentSearchTarget(occurrence, "second")));
        assertFalse(target.matches(null));
    }

    @Test
    public void detachedAndReopenedPageRejectsOldDialogResult() {
        Object page = new Object();
        CommentSearchTarget target = new CommentSearchTarget(page, null);
        assertTrue(target.matches(new CommentSearchTarget(page, null)));
        assertFalse(target.matches(new CommentSearchTarget(new Object(), null)));
    }
}
