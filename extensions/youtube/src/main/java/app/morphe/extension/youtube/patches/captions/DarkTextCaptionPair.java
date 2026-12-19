/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionXml.attributes;

import androidx.annotation.Nullable;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.Logger;

/** Recognizes YTSubConverter's ExpandLineForDarkText output before native sampling. */
public final class DarkTextCaptionPair {
    private static final Set<String> PARAGRAPH = Set.of("t", "d", "wp", "ws");
    private static final Set<String> PEN = Set.of("id", "fc", "fo", "bc", "bo", "ec", "et",
            "fs", "sz", "of", "b", "i", "u");
    private static final Set<String> PEN_TRANSFORM = Set.of("id", "fc", "fo", "bc", "bo", "ec", "et");
    private static final ThreadLocal<Map<Integer, List<Interval>>> pending = new ThreadLocal<>();
    private static final ReferenceQueue<List<?>> expired = new ReferenceQueue<>();
    private static final Map<TextKey, Map<Integer, Integer>> selections = new ConcurrentHashMap<>();

    private DarkTextCaptionPair() {}

    public static boolean isPatchIncluded() { return false; }

    record Interval(long start, long end) {}

    private static final class TextKey extends WeakReference<List<?>> {
        private final int hash;

        TextKey(List<?> text, ReferenceQueue<List<?>> queue) {
            super(text, queue);
            hash = System.identityHashCode(text);
        }

        @Override public int hashCode() { return hash; }

        @Override public boolean equals(Object other) {
            if (other == this) return true;
            List<?> text = get();
            return text != null && other instanceof TextKey key && text == key.get();
        }
    }

    public static void finish() {
        pending.remove();
        TextKey key;
        while ((key = (TextKey) expired.poll()) != null) selections.remove(key);
    }

    static void capture(Document source) {
        Map<Integer, List<Interval>> pairs = read(source);
        if (!pairs.isEmpty()) pending.set(pairs);
    }

    public interface TextHistory {
        List<?> patch_getDarkPairStarts();
        List<?> patch_getDarkPairEnds();
        List<?> patch_getDarkPairText();
    }

    public static void bind(int position, TextHistory history) {
        if (pending.get() != null) bind(position, history.patch_getDarkPairStarts(),
                history.patch_getDarkPairEnds(), history.patch_getDarkPairText());
    }

    /** Binds XML evidence to the unchanged native text history of this position. */
    public static void bind(int position, List<?> starts, List<?> ends, List<?> text) {
        Map<Integer, List<Interval>> pairs = pending.get();
        if (pairs == null) return;
        List<Interval> intervals = pairs.remove(position);
        if (intervals == null || starts.size() != ends.size() || starts.size() != text.size()) return;
        Map<Integer, Integer> indexes = indexes(intervals, starts, ends);
        if (!indexes.isEmpty()) selections.put(new TextKey(text, expired), indexes);
    }

    static Map<Integer, Integer> indexes(List<Interval> intervals, List<?> starts, List<?> ends) {
        Map<Integer, Integer> indexes = new HashMap<>();
        int i = 0;
        long priorEnd = Long.MIN_VALUE;
        for (Interval interval : intervals) {
            while (i < starts.size() && (Long) starts.get(i) < interval.start) {
                priorEnd = Math.max(priorEnd, (Long) ends.get(i++));
            }
            if (i + 1 >= starts.size()) break;
            if (priorEnd <= interval.start
                    && starts.get(i).equals(interval.start) && starts.get(i + 1).equals(interval.start)
                    && ends.get(i).equals(interval.end) && ends.get(i + 1).equals(interval.end)
                    && (i + 2 == starts.size() || (Long) starts.get(i + 2) >= interval.end)) {
                indexes.put(i + 1, i);
            }
        }
        return indexes;
    }

    /** Called for the normal sampler's visible and reserved text reads only. */
    public static Object sampleText(List<?> text, int index) {
        if (selections.isEmpty()) return text.get(index);
        Map<Integer, Integer> indexes = selections.get(new TextKey(text, null));
        return text.get(indexes == null ? index : indexes.getOrDefault(index, index));
    }

    static Map<Integer, List<Interval>> read(@Nullable Document source) {
        if (source == null) return Map.of();
        Element root = source.getDocumentElement();
        Element head = null, body = null;
        for (Element child : CaptionXml.children(root)) {
            if (child.getTagName().equals("head") && head == null) head = child;
            else if (child.getTagName().equals("body") && body == null) body = child;
            else return Map.of();
        }
        if (head == null || body == null) return Map.of();

        Map<Integer, Element> pens = new HashMap<>();
        Set<Integer> positions = new java.util.HashSet<>(), styles = new java.util.HashSet<>();
        for (Element child : CaptionXml.children(head)) {
            int id = number(child, "id");
            if (id < 0) return Map.of();
            boolean added = switch (child.getTagName()) {
                case "pen" -> pens.putIfAbsent(id, child) == null;
                case "wp" -> positions.add(id);
                case "ws" -> styles.add(id);
                default -> false;
            };
            if (!added) return Map.of();
        }

        // No paragraph can match without both window definitions and two distinct pens.
        if (positions.isEmpty() || styles.isEmpty() || pens.size() < 2) return Map.of();

        // Window updates and append are outside this writer pattern. Leave those tracks native.
        List<Element> events = CaptionXml.children(body);
        Map<Integer, Long> latestEnd = new HashMap<>();
        Map<Integer, List<Interval>> pairs = new HashMap<>();
        Map<Integer, Integer> previousStarts = new HashMap<>();
        for (int i = 0; i < events.size(); i++) {
            Element event = events.get(i);
            if (!event.getTagName().equals("p") || !attributes(event, PARAGRAPH)) return Map.of();
            final int position = event.hasAttribute("wp") ? number(event, "wp") : 0;
            final int style = event.hasAttribute("ws") ? number(event, "ws") : -1;
            int start = number(event, "t"), duration = number(event, "d");
            if (position < 0 || start < 0 || duration <= 0) return Map.of();
            long end = (long) start + duration;
            if (end > Integer.MAX_VALUE) return Map.of();
            Integer previousStart = previousStarts.put(position, start);
            if (previousStart != null && previousStart > start) return Map.of();
            List<Interval> atPosition = pairs.computeIfAbsent(position, key -> new ArrayList<>());
            if (!atPosition.isEmpty() && start < atPosition.get(atPosition.size() - 1).end) {
                atPosition.remove(atPosition.size() - 1);
            }
            long priorEnd = latestEnd.getOrDefault(position, -1L);
            latestEnd.put(position, Math.max(priorEnd, end));
            if (priorEnd > start || !positions.contains(position) || !styles.contains(style)
                    || i + 1 >= events.size()) continue;
            Element copy = events.get(i + 1);
            if (copy.getTagName().equals("p") && sameAttributes(event, copy, Set.of())
                    && transformed(event, copy, pens)) {
                atPosition.add(new Interval(start, end));
                i++;
            }
        }
        pairs.values().removeIf(List::isEmpty);
        return pairs;
    }

    private static boolean transformed(Element original, Element copy, Map<Integer, Element> pens) {
        boolean dark = false;
        Node first = original.getFirstChild(), second = copy.getFirstChild();
        while (first != null && second != null) {
            // The converter emits a bare ZWSP after the first section; delivered SRV3
            // can instead wrap it in an unstyled s. Only match identical padding.
            if (first.getNodeType() == Node.TEXT_NODE && second.getNodeType() == Node.TEXT_NODE
                    && "\u200b".equals(first.getNodeValue()) && "\u200b".equals(second.getNodeValue())) {
                first = first.getNextSibling();
                second = second.getNextSibling();
                continue;
            }
            if (!(first instanceof Element a) || !(second instanceof Element b)
                    || !a.getTagName().equals("s") || !b.getTagName().equals("s")
                    || !attributes(a, Set.of("p")) || !attributes(b, Set.of("p"))
                    || a.getFirstChild() == null || b.getFirstChild() == null
                    || a.getFirstChild() != a.getLastChild() || b.getFirstChild() != b.getLastChild()
                    || a.getFirstChild().getNodeType() != Node.TEXT_NODE
                    || b.getFirstChild().getNodeType() != Node.TEXT_NODE
                    || !a.getTextContent().equals(b.getTextContent())) return false;
            if (!a.hasAttribute("p") && !b.hasAttribute("p")) {
                // The uploaded form can contain unstyled, zero-width padding.
                if (!a.getTextContent().equals("\u200b")) return false;
            } else {
                Element from = pens.get(number(a, "p")), to = pens.get(number(b, "p"));
                if (from == null || to == null || !attributes(from, PEN) || !attributes(to, PEN)
                        || !sameAttributes(from, to, PEN_TRANSFORM)
                        || number(to, "fo") != 0 || number(to, "bo") != 0
                        || to.hasAttribute("bc") || to.hasAttribute("et") || to.hasAttribute("ec")) return false;
                int before = rgb(from), after = rgb(to);
                int foreground = number(from, "fo"), background = number(from, "bo");
                if (before < 0 || after < 0 || foreground < 0 || foreground > 255
                        || background < 0 || background > 255) return false;
                boolean brightened = foreground > 0 && maxChannel(before) < 128;
                if (after != (brightened ? brighten(before) : before)) return false;
                dark |= brightened;
            }
            first = first.getNextSibling();
            second = second.getNextSibling();
        }
        return dark && first == null && second == null;
    }

    private static int maxChannel(int rgb) {
        return Math.max(rgb >> 16, Math.max(rgb >> 8 & 255, rgb & 255));
    }

    private static int brighten(int rgb) {
        float factor = 255f / Math.max(1, maxChannel(rgb));
        return (int) Math.rint(Math.max(1, rgb >> 16) * factor) << 16
                | (int) Math.rint(Math.max(1, rgb >> 8 & 255) * factor) << 8
                | (int) Math.rint(Math.max(1, rgb & 255) * factor);
    }

    private static int rgb(Element element) {
        String value = element.getAttribute("fc");
        if (value.length() != 7 || value.charAt(0) != '#') return -1;
        try {
            return Integer.parseInt(value.substring(1), 16);
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid caption pen color");
            return -1;
        }
    }

    private static int number(Element element, String name) {
        try {
            return Integer.parseInt(element.getAttribute(name));
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid numeric pen attribute: " + name);
            return -1;
        }
    }

    private static boolean sameAttributes(Element a, Element b, Set<String> except) {
        var attrs = a.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String name = attr.getNodeName();
            if (!except.contains(name) && !attr.getNodeValue().equals(b.getAttribute(name))) return false;
        }
        attrs = b.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            String name = attrs.item(i).getNodeName();
            if (!except.contains(name) && !a.hasAttribute(name)) return false;
        }
        return true;
    }
}
