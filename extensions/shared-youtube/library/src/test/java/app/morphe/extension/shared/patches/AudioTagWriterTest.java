/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.media.MediaDataSource;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.patches.AudioTagWriter.Artwork;
import app.morphe.extension.shared.patches.AudioTagWriter.OggStream;
import app.morphe.extension.shared.patches.AudioTagWriter.Tags;

public class AudioTagWriterTest {

    private static final Tags TITLE_ONLY = new Tags("Title", null, "", null, null);

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    /**
     * Returns at most a few bytes at once, as a stream that is still loading does.
     */
    private static final class Source extends MediaDataSource {
        private final byte[] data;

        Source(byte[] data) {
            this.data = data;
        }

        @Override
        public int readAt(long position, byte[] buffer, int offset, int size) {
            final int count = Math.min(Math.min(size, 5), (int) (data.length - position));
            if (count <= 0) return -1;
            System.arraycopy(data, (int) position, buffer, offset, count);
            return count;
        }

        @Override
        public long getSize() {
            return data.length;
        }

        @Override
        public void close() {
        }
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            output.write(part, 0, part.length);
        }
        return output.toByteArray();
    }

    private static byte[] box(String type, byte[]... content) {
        byte[] body = concat(content);
        return concat(ByteBuffer.allocate(4).putInt(8 + body.length).array(),
                type.getBytes(StandardCharsets.ISO_8859_1), body);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] write(byte[] file, Tags tags) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        AudioTagWriter.writeMp4(new Source(file), output, tags, () -> { });
        return output.toByteArray();
    }

    /**
     * @return The content of the first box with the path, such as "moov/udta".
     */
    private static byte[] find(byte[] data, String path) {
        final int separator = path.indexOf('/');
        String wanted = separator < 0 ? path : path.substring(0, separator);
        ByteBuffer buffer = ByteBuffer.wrap(data);
        while (buffer.remaining() >= 8) {
            byte[] type = new byte[4];
            byte[] content = new byte[buffer.getInt() - 8];
            buffer.get(type).get(content);
            if (new String(type, StandardCharsets.ISO_8859_1).equals(wanted)) {
                if (wanted.equals("meta")) content = Arrays.copyOfRange(content, 4, content.length);
                return separator < 0 ? content : find(content, path.substring(separator + 1));
            }
        }
        throw new AssertionError("No box: " + path);
    }

    private static String text(byte[] file, String tag) {
        byte[] value = find(file, "moov/udta/meta/ilst/" + tag + "/data");
        assertEquals("UTF-8", 1, ByteBuffer.wrap(value).getInt());
        return new String(value, 8, value.length - 8, StandardCharsets.UTF_8);
    }

    @Test
    public void tagsAreAddedToTheMovieBox() throws IOException {
        byte[] type = box("ftyp", ascii("dash"));
        byte[] header = box("mvhd", ascii("header"));
        byte[] media = concat(box("moof", ascii("fragment")), box("mdat", ascii("audio")));
        byte[] file = concat(type, box("moov", header, box("udta", ascii("encoder")), box("mvex")), media);
        byte[] cover = {1, 2, 3};

        byte[] tagged = write(file, new Tags("Títle", "Artist", "Album", new Artwork(cover, "image/png", 2, 2), null));

        assertEquals("Títle", text(tagged, "©nam"));
        assertEquals("Artist", text(tagged, "©ART"));
        assertEquals("Album", text(tagged, "©alb"));
        byte[] artwork = find(tagged, "moov/udta/meta/ilst/covr/data");
        assertEquals("PNG", 14, ByteBuffer.wrap(artwork).getInt());
        assertArrayEquals(cover, Arrays.copyOfRange(artwork, 8, artwork.length));

        assertArrayEquals(ascii("header"), find(tagged, "moov/mvhd"));
        assertFalse("Old user data is replaced", new String(tagged, StandardCharsets.ISO_8859_1).contains("encoder"));
        assertArrayEquals(type, Arrays.copyOf(tagged, type.length));
        assertArrayEquals(media, Arrays.copyOfRange(tagged, tagged.length - media.length, tagged.length));
    }

    @Test
    public void emptyTagsAreLeftOut() throws IOException {
        byte[] tagged = write(box("moov", box("mvex")), TITLE_ONLY);
        byte[] items = find(tagged, "moov/udta/meta/ilst");
        assertEquals("Only the title", items.length, ByteBuffer.wrap(items).getInt());
    }

    @Test
    public void otherFilesAreCopiedWithoutTags() throws IOException {
        byte[] notFragmented = concat(box("ftyp"), box("moov", box("mvhd")), box("mdat", ascii("audio")));
        byte[] mediaFirst = concat(box("mdat", ascii("audio")), box("moov", box("mvex")));
        byte[] cutOff = concat(ByteBuffer.allocate(4).putInt(500).array(), ascii("moov"), ascii("rest"));
        byte[] notMp4 = ascii("not an MP4 file at all");
        for (byte[] file : new byte[][]{notFragmented, mediaFirst, cutOff, notMp4, new byte[0]}) {
            assertArrayEquals(file, write(file, TITLE_ONLY));
        }
    }

    @Test
    public void opusCommentsHoldTheTags() throws IOException {
        ByteBuffer comments = ByteBuffer.wrap(AudioTagWriter.createOpusTags(
                new Tags("Title", "Artist", null, null, null))).order(ByteOrder.LITTLE_ENDIAN);
        byte[] magic = new byte[8];
        comments.get(magic);
        assertEquals("OpusTags", new String(magic, StandardCharsets.ISO_8859_1));
        assertEquals("Morphe", readString(comments));
        assertEquals(2, comments.getInt());
        assertEquals("TITLE=Title", readString(comments));
        assertEquals("ARTIST=Artist", readString(comments));
        assertFalse(comments.hasRemaining());
    }

    private static String readString(ByteBuffer buffer) {
        byte[] text = new byte[buffer.getInt()];
        buffer.get(text);
        return new String(text, StandardCharsets.UTF_8);
    }

    @Test
    public void samplesOfOpusPackets() {
        assertEquals("SILK, 20 ms", 960, samples(1 << 3));
        assertEquals("SILK, 60 ms, 2 frames", 5760, samples(3 << 3 | 1));
        assertEquals("Hybrid, 10 ms", 480, samples(12 << 3));
        assertEquals("CELT, 2.5 ms", 120, samples(16 << 3));
        assertEquals("CELT, 20 ms", 960, samples(31 << 3));
        assertEquals("CELT, 20 ms, 3 frames in the second byte", 2880, samples(31 << 3 | 3, 3));
        assertEquals(0, samples(31 << 3 | 3));
        assertEquals(0, samples());
    }

    private static int samples(int... packet) {
        byte[] bytes = new byte[packet.length];
        for (int i = 0; i < packet.length; i++) {
            bytes[i] = (byte) packet[i];
        }
        return AudioTagWriter.getOpusPacketSamples(bytes, bytes.length);
    }

    private record Page(int flags, long granule, int sequence, byte[] segments, byte[] body) {
    }

    private static List<Page> readPages(byte[] file) {
        List<Page> pages = new ArrayList<>();
        ByteBuffer buffer = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        while (buffer.hasRemaining()) {
            final int start = buffer.position();
            byte[] magic = new byte[4];
            buffer.get(magic);
            assertEquals("OggS", new String(magic, StandardCharsets.ISO_8859_1));
            assertEquals(0, buffer.get());
            final int flags = buffer.get();
            final long granule = buffer.getLong();
            assertEquals(77, buffer.getInt());
            final int sequence = buffer.getInt();
            final int checksum = buffer.getInt();
            byte[] segments = new byte[buffer.get() & 0xFF];
            buffer.get(segments);
            int size = 0;
            for (byte segment : segments) {
                size += segment & 0xFF;
            }
            byte[] body = new byte[size];
            buffer.get(body);

            byte[] page = Arrays.copyOfRange(file, start, buffer.position());
            Arrays.fill(page, 22, 26, (byte) 0);
            assertEquals(checksum, checksum(page));
            pages.add(new Page(flags, granule, sequence, segments, body));
        }
        return pages;
    }

    /**
     * CRC-32 of the Ogg format, one bit at a time.
     */
    private static int checksum(byte[] page) {
        int crc = 0;
        for (byte b : page) {
            crc ^= (b & 0xFF) << 24;
            for (int bit = 0; bit < 8; bit++) {
                crc = crc < 0 ? (crc << 1) ^ 0x04C11DB7 : crc << 1;
            }
        }
        return crc;
    }

    @Test
    public void oggPagesHoldThePackets() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        OggStream ogg = new OggStream(output, 77);
        byte[] exact = new byte[255];
        ogg.addPacket(new byte[]{1, 2, 3}, 2, 0);
        ogg.flushPage(false);
        ogg.flushPage(false);
        ogg.addPacket(exact, exact.length, 960);
        ogg.addPacket(new byte[]{4}, 1, 1920);
        ogg.flushPage(true);

        List<Page> pages = readPages(output.toByteArray());
        assertEquals("A page without packets is not written", 2, pages.size());
        assertEquals("First page", 2, pages.get(0).flags);
        assertArrayEquals(new byte[]{1, 2}, pages.get(0).body);
        assertEquals("Last page", 4, pages.get(1).flags);
        assertEquals(1920, pages.get(1).granule);
        assertEquals(1, pages.get(1).sequence);
        assertArrayEquals("A full segment is followed by the end of its packet",
                new byte[]{(byte) 255, 0, 1}, pages.get(1).segments);
    }

    @Test
    public void largePacketIsContinuedOnTheNextPage() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        OggStream ogg = new OggStream(output, 77);
        byte[] packet = new byte[255 * 255 + 10];
        Arrays.fill(packet, (byte) 7);
        ogg.addPacket(packet, packet.length, 960);
        ogg.flushPage(true);

        List<Page> pages = readPages(output.toByteArray());
        assertEquals(2, pages.size());
        assertEquals("No packet ends on the page", -1, pages.get(0).granule);
        assertEquals("Continued and last page", 5, pages.get(1).flags);
        assertEquals(960, pages.get(1).granule);
        assertEquals(packet.length, pages.get(0).body.length + pages.get(1).body.length);
        assertTrue(pages.get(0).segments.length == 255 && pages.get(1).segments.length == 1);
    }
}
