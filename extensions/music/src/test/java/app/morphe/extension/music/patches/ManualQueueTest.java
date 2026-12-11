package app.morphe.extension.music.patches;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ManualQueueTest {
    @Test public void exactOccurrenceAndLinks() {
        assertEquals("BQqf7AuZpYM", ManualQueue.id("https://youtu.be/BQqf7AuZpYM"));
        Object a = new String("same"), b = new String("same"), target = new String("same");
        Object[] before = {a, b};
        assertTrue(ManualQueue.index(before, b) == 1);
        assertTrue(!ManualQueue.inserted(before, before, 1));
        assertTrue(ManualQueue.inserted(before, new Object[]{a, target, b}, 1));
        assertTrue(!ManualQueue.inserted(before, new Object[]{b, target, a}, 1));
        assertTrue(!ManualQueue.inserted(before, new Object[]{a, b, b}, 1));
        assertTrue(ManualQueue.replaced(before, new Object[]{a,target}, 1, target));
        assertFalse(ManualQueue.replaced(before, new Object[]{target,b}, 1, target));
        assertFalse(ManualQueue.replaced(before, new Object[]{a,target,b}, 1, target));
        assertEquals("bXJl5HbHfI0", ManualQueue.id("https://youtube.com/watch?si=abc&v=bXJl5HbHfI0"));
        assertEquals("bXJl5HbHfI0", ManualQueue.id("https://music.youtube.com/watch?v=bXJl5HbHfI0&si=abc"));
        assertTrue(ManualQueue.id("https://youtu.be/bXJl5HbHfI0?t=20").equals("bXJl5HbHfI0"));
        assertTrue(ManualQueue.id("https://music.youtube.com/watch?v=bXJl5HbHfI0").equals("bXJl5HbHfI0"));
        assertTrue(ManualQueue.id("https://youtube.com.fake/watch?v=bXJl5HbHfI0") == null);
        assertTrue(ManualQueue.id("https://youtube.com/watch?v=bXJl5HbHfI0&v=UTOZWO1rGzE") == null);
    }

    @Test public void rawIdsAndCommonLinksNormalizeWithoutNetwork() {
        String id = "bXJl5HbHfI0";
        for (String input : new String[]{id, "  " + id + "\n",
                "https://www.youtube.com/watch?v=" + id + "&list=PL123#t=42",
                "https://music.youtube.com/watch?v=" + id,
                "https://m.youtube.com/shorts/" + id,
                "https://youtu.be/" + id + "?si=test"}) assertEquals(id, ManualQueue.id(input));
        for (String input : new String[]{"", "short", id + "a", "bXJl5HbHfI!",
                "https://youtube.com@evil.test/watch?v=" + id,
                "https://youtube.com:443/watch?v=" + id,
                "https://youtu.be/" + id + "/extra", "javascript:" + id}) assertNull(ManualQueue.id(input));
    }

    @Test public void liveWarningsRejectOriginalAndCurrentButAllowEditingToNewTarget() {
        String a = "U2do6ndKTDs", b = "bXJl5HbHfI0", c = "UTOZWO1rGzE";
        assertEquals("morphe_music_replace_song_invalid_link", ManualQueue.inputError(null, a));
        assertEquals("morphe_music_replace_song_same_original", ManualQueue.inputError(a, a));
        assertNull(ManualQueue.inputError(c, a));
        assertNull(ManualQueue.inputError(b, a));
    }
}
