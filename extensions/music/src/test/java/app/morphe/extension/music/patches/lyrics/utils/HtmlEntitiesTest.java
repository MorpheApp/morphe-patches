/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6593
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class HtmlEntitiesTest {

    @Test
    public void decodeReturnsNullAndSamePlainStringUnchanged() {
        assertNull(HtmlEntities.decode(null));
        assertEquals("", HtmlEntities.decode(""));
        String plain = "It's true";
        assertSame(plain, HtmlEntities.decode(plain));
        String unknown = "Tom & Jerry; &unknown;";
        assertSame(unknown, HtmlEntities.decode(unknown));
    }

    @Test
    public void decodeHandlesNamedNumericAndHexEntities() {
        assertEquals("It's \"true\" & <loud>\u00A0’‘”“–—…",
                HtmlEntities.decode(
                        "It&apos;s &quot;true&quot; &amp; &lt;loud&gt;&nbsp;"
                                + "&rsquo;&lsquo;&rdquo;&ldquo;&ndash;&mdash;&hellip;"));
        assertEquals("I'm here 😀", HtmlEntities.decode("I&#39;m here &#x1F600;"));
        assertEquals("It's", HtmlEntities.decode("It&#x27;s"));
        assertEquals("It's", HtmlEntities.decode("It&APOS;s"));
    }

    @Test
    public void decodeDoesNotDoubleUnescapeAmpersandSequences() {
        assertEquals("&apos;", HtmlEntities.decode("&amp;apos;"));
        assertEquals("Tom & It's", HtmlEntities.decode("Tom & It&apos;s"));
        assertEquals("&#+39; &#-1; &#55296;", HtmlEntities.decode("&#+39; &#-1; &#55296;"));
    }

    @Test
    public void decodeHandlesMultipleAndMixedEntities() {
        assertEquals("AB", HtmlEntities.decode("&#65;&#66;"));
        assertEquals("A&B", HtmlEntities.decode("&#65;&amp;&#66;"));
        assertEquals("J", HtmlEntities.decode("&#x4a;"));
        assertEquals("B", HtmlEntities.decode("&#X42;"));
    }

    @Test
    public void decodeKeepsInvalidNumericEntities() {
        assertEquals("&#xZZZ;", HtmlEntities.decode("&#xZZZ;"));
        assertEquals("&#abc;", HtmlEntities.decode("&#abc;"));
        assertEquals("&#9999999;", HtmlEntities.decode("&#9999999;"));
        assertEquals("&#x;", HtmlEntities.decode("&#x;"));
        assertEquals("&#0;", HtmlEntities.decode("&#0;"));
        assertEquals("&#xFFFFFFFFFF;", HtmlEntities.decode("&#xFFFFFFFFFF;"));
    }
}
