package app.morphe.extension.youtube.learning;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FeedVideoRulesTest {

    @Test
    public void videoLockupTypeIsVideo() {
        assertTrue(FeedVideoRules.isVideoLockup(1)); // Read from a real Home feed.
    }

    @Test
    public void mixLockupTypeIsNotVideo() {
        assertFalse(FeedVideoRules.isVideoLockup(2)); // Read from a real Home feed, a mix card.
    }

    @Test
    public void unsetOrUnknownLockupTypesAreNotVideo() {
        assertFalse(FeedVideoRules.isVideoLockup(0)); // Protobuf default when the field is missing.
        assertFalse(FeedVideoRules.isVideoLockup(-1));
        assertFalse(FeedVideoRules.isVideoLockup(9999));
    }

    @Test
    public void classicWithoutStackIsVideo() {
        assertTrue(FeedVideoRules.isVideoWithContext(0));
    }

    @Test
    public void classicWithStackIsNotVideo() {
        assertFalse(FeedVideoRules.isVideoWithContext(1)); // Playlists and mixes draw a stack.
        assertFalse(FeedVideoRules.isVideoWithContext(2));
    }
}
