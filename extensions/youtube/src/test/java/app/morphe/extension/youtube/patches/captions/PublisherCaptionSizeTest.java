/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import org.junit.Test;
import java.lang.reflect.Array;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class PublisherCaptionSizeTest extends CaptionsEnabledTest {
    private record Entry(Object span, int start, int end, int flags) {}

    private static Object pen(int size) {
        return Proxy.newProxyInstance(PublisherCaptionSizeTest.class.getClassLoader(),
                new Class<?>[]{NativeCaptionFormatting.Pen.class}, (proxy, method, args) -> {
                    assertEquals("patch_getCaptionSize", method.getName());
                    return size;
                });
    }

    private static Spannable text(List<Entry> spans) {
        return (Spannable) Proxy.newProxyInstance(PublisherCaptionSizeTest.class.getClassLoader(),
                new Class<?>[]{Spannable.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "length" -> 10;
                    case "getSpans" -> {
                        Class<?> type = (Class<?>) args[2];
                        Object[] result = spans.stream().map(Entry::span).filter(type::isInstance).toArray();
                        Object array = Array.newInstance(type, result.length);
                        System.arraycopy(result, 0, array, 0, result.length);
                        yield array;
                    }
                    case "getSpanStart" -> spans.stream().filter(e -> e.span == args[0]).findFirst().orElseThrow().start;
                    case "getSpanEnd" -> spans.stream().filter(e -> e.span == args[0]).findFirst().orElseThrow().end;
                    case "getSpanFlags" -> spans.stream().filter(e -> e.span == args[0]).findFirst().orElseThrow().flags;
                    case "removeSpan" -> { spans.removeIf(e -> e.span == args[0]); yield null; }
                    case "setSpan" -> { spans.add(new Entry(args[0], (int) args[1], (int) args[2], (int) args[3])); yield null; }
                    default -> throw new AssertionError(method.getName());
                });
    }

    @Test public void disabledCaptionsKeepNativeSizeAndSkipPublisherPens() {
        CaptionsActive.overrideForTest(false, false);
        for (int size : new int[]{50, 80}) {
            var nativeSize = new Entry(new RelativeSizeSpan(size / 100f), 0, 10, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            List<Entry> spans = new ArrayList<>(List.of(nativeSize));
            NativeCaptionFormatting.applyPublisherSize(text(spans), pen(size));
            assertEquals(1, spans.size());
            assertSame(nativeSize, spans.get(0));
        }
        // No rich-text hook should inspect or modify the native segment when disabled.
        var segment = new SpannableStringBuilder() {
            @Override public int length() { throw new AssertionError("Unexpected segment access"); }
        };
        TranslatedCaptionPensPatch.applyScriptOffset(segment, 2);
        NativeCaptionFormatting.applyPen(segment, pen(50));
    }

    @Test public void replacesOnePublisherSpanInsteadOfStackingAndPreservesOtherSpans() {
        RelativeSizeSpan publisher = new RelativeSizeSpan(0.2f);
        RelativeSizeSpan unrelated = new RelativeSizeSpan(0.5f) {};
        ForegroundColorSpan color = new ForegroundColorSpan(0xFF123456);
        int flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE | (3 << Spanned.SPAN_PRIORITY_SHIFT);
        List<Entry> spans = new ArrayList<>(List.of(new Entry(publisher, 0, 10, flags),
                new Entry(unrelated, 0, 10, 33), new Entry(color, 0, 10, 33)));
        Spannable text = text(spans);
        NativeCaptionFormatting.applyPublisherSize(text, pen(20));
        assertEquals(3, spans.size());
        assertTrue(spans.stream().noneMatch(e -> e.span == publisher));
        assertTrue(spans.stream().anyMatch(e -> e.span == unrelated));
        assertTrue(spans.stream().anyMatch(e -> e.span == color));
        Entry replacement = spans.stream().filter(e -> e.span.getClass() == RelativeSizeSpan.class).findFirst().orElseThrow();
        assertEquals(0, replacement.start);
        assertEquals(10, replacement.end);
        assertEquals(flags, replacement.flags);
        NativeCaptionFormatting.applyPublisherSize(text, pen(20));
        assertEquals(3, spans.size());
    }

    @Test public void preservesScriptOffsetsAfterCorrectedSize() {
        for (int offset : new int[]{0, 2}) {
            List<Entry> spans = new ArrayList<>(List.of(new Entry(new RelativeSizeSpan(0.2f), 0, 10, 33)));
            Spannable text = text(spans);
            NativeCaptionFormatting.applyPublisherSize(text, pen(20));
            TranslatedCaptionPensPatch.applyScriptOffsetToRange(text, 0, 10, offset);
            assertEquals(2, spans.size());
            assertEquals(RelativeSizeSpan.class, spans.get(0).span.getClass());
            assertEquals(offset == 0 ? SubscriptSpan.class : SuperscriptSpan.class, spans.get(1).span.getClass());
        }
    }

    @Test public void normalLargeAndMissingSizesDoNotTouchTheText() {
        Spannable untouched = (Spannable) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{Spannable.class}, (proxy, method, args) -> { throw new AssertionError(method.getName()); });
        for (int size : new int[]{-1, 100, 180, 300, Integer.MAX_VALUE}) {
            NativeCaptionFormatting.applyPublisherSize(untouched, pen(size));
        }
        NativeCaptionFormatting.applyPublisherSize(untouched, new Object());
    }

    @Test public void doesNotAddMissingSpansOrReplacePartialSizeRuns() {
        List<Entry> empty = new ArrayList<>();
        NativeCaptionFormatting.applyPublisherSize(text(empty), pen(20));
        assertTrue(empty.isEmpty());
        RelativeSizeSpan partial = new RelativeSizeSpan(0.5f);
        List<Entry> spans = new ArrayList<>(List.of(new Entry(partial, 1, 8, 33)));
        NativeCaptionFormatting.applyPublisherSize(text(spans), pen(20));
        assertSame(partial, spans.get(0).span);
    }
}
