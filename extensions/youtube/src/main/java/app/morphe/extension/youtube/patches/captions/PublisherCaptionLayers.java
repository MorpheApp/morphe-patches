/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionXml.attributes;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;

/** Keep simultaneous, independently painted YTT layers in separate native window histories. */
final class PublisherCaptionLayers {
    private static final Set<String> POSITION = Set.of("id", "ap", "ah", "av");
    private static final Set<String> PARAGRAPH = Set.of("t", "d", "wp", "ws", "p");
    private static final Set<String> SECTION = Set.of("p");
    private static final Set<String> TIMED_SECTION = Set.of("p", "t");
    private static final int MAX_EXTRA_WINDOWS = 256;
    private static final int MAX_LAYERS = 4;
    private static final int MAX_ANIMATION_LANES = 32;
    private static final Set<String> PLAIN_WINDOW = Set.of("id", "ju", "pd", "sd", "wfo");
    private static final Set<String> LAYER_PEN = Set.of("id", "fc", "fo", "bc", "bo", "ec", "et",
            "fs", "sz", "of", "b", "i", "u");
    /** YTT pen edge types. */
    private static final int EDGE_UNIFORM = 3;
    private static final int EDGE_DROP_SHADOW = 4;

    private PublisherCaptionLayers() {}

    private record Event(Element element, long start, long end) {}
    private record Lane(Event event, String visibleText) {}

    static byte[] repair(byte[] input, Document doc) {
        try {
            if (doc == null) return input;
            List<Element> root = CaptionXml.children(doc.getDocumentElement());
            if (root.size() != 2 || !root.get(0).getTagName().equals("head")
                    || !root.get(1).getTagName().equals("body")) return input;
            Element head = root.get(0);
            Map<Integer, Element> positions = new HashMap<>(), pens = new HashMap<>(), styles = new HashMap<>();
            int nextId = 0;
            for (Element element : CaptionXml.children(head)) {
                Map<Integer, Element> definitions = switch (element.getTagName()) {
                    case "wp" -> positions;
                    case "ws" -> styles;
                    case "pen" -> pens;
                    default -> null;
                };
                int id = number(element, "id");
                if (definitions == null || id < 0 || definitions.putIfAbsent(id, element) != null) return input;
                if (definitions == positions) nextId = Math.max(nextId, id);
            }
            // A supported painted layer group needs explicit position, style and pen definitions.
            if (positions.isEmpty() || styles.isEmpty() || pens.size() < 2
                    || nextId > Integer.MAX_VALUE - MAX_EXTRA_WINDOWS) return input;
            Map<Integer, List<Event>> byPosition = new LinkedHashMap<>();
            for (Element event : CaptionXml.children(root.get(1))) {
                // Explicit window updates and append tracks must retain their native identities.
                if (!event.getTagName().equals("p") || !attributes(event, PARAGRAPH)) return input;
                int wp = event.hasAttribute("wp") ? number(event, "wp") : 0;
                long start = number(event, "t"), duration = number(event, "d");
                if (wp < 0 || start < 0 || duration <= 0 || start + duration > Integer.MAX_VALUE) return input;
                nextId = Math.max(nextId, wp);
                byPosition.computeIfAbsent(wp, key -> new ArrayList<>()).add(new Event(event, start, start + duration));
            }
            if (nextId > Integer.MAX_VALUE - MAX_EXTRA_WINDOWS) return input;
            // The recognition policies differ, but both assign events to reusable lanes.
            Map<Event, Integer> assignments = new IdentityHashMap<>();
            if (!assignAnimation(byPosition, positions, pens, styles, assignments)) {
                assignments.clear();
                for (var entry : byPosition.entrySet()) {
                    if (!validPosition(positions.get(entry.getKey()), entry.getKey())
                            || !nonOverlappingGroups(entry.getValue())) continue;
                    List<Event> events = entry.getValue();
                    for (int i = 0; i < events.size();) {
                        int end = groupEnd(events, i);
                        if (end - i > 1 && end - i <= MAX_LAYERS
                                && isLayerGroup(events.subList(i, end), pens, styles)) {
                            for (int n = i + 1; n < end; n++) assignments.put(events.get(n), n - i);
                        }
                        i = end;
                    }
                }
            }
            int extra = 0;
            for (var entry : byPosition.entrySet()) {
                List<Integer> laneIds = new ArrayList<>();
                for (Event event : entry.getValue()) {
                    int lane = assignments.getOrDefault(event, 0);
                    if (lane == 0) continue;
                    if (extra + Math.max(0, lane - laneIds.size()) > MAX_EXTRA_WINDOWS) return input;
                    while (laneIds.size() < lane) {
                        Element clone = (Element) positions.get(entry.getKey()).cloneNode(true);
                        clone.setAttribute("id", Integer.toString(++nextId));
                        head.appendChild(clone);
                        laneIds.add(nextId);
                        extra++;
                    }
                    event.element.setAttribute("wp", Integer.toString(laneIds.get(lane - 1)));
                }
            }
            if (extra == 0) return input;
            byte[] repaired = CaptionXml.write(doc);
            return repaired.length <= CaptionXml.MAX_BYTES ? repaired : input;
        } catch (Exception ex) {
            Logger.printException(() -> "Publisher layer repair failure", ex);
            return input;
        }
    }

    /**
     * Only recognize the padded converter format with explicit static windows and evidence of
     * more than four simultaneous, independently painted fragments. Plan before mutating: an
     * ambiguous event anywhere in the track keeps the existing native/dark-pair policy.
     */
    private static boolean assignAnimation(Map<Integer, List<Event>> byPosition,
            Map<Integer, Element> positions, Map<Integer, Element> pens, Map<Integer, Element> styles,
            Map<Event, Integer> assignments) {
        int extra = 0;
        boolean dense = false;
        for (var entry : byPosition.entrySet()) {
            if (!validPosition(positions.get(entry.getKey()), entry.getKey())) return false;
            List<Lane> lanes = new ArrayList<>();
            long previousStart = -1;
            for (Event event : entry.getValue()) {
                if (event.start < previousStart) return false;
                previousStart = event.start;
                String text = animationText(event.element, pens, styles);
                if (text == null) return false;
                int free = -1, active = 1;
                boolean distinct = false;
                for (int i = 0; i < lanes.size(); i++) {
                    Lane lane = lanes.get(i);
                    if (lane.event.end <= event.start) {
                        if (free < 0) free = i;
                    } else {
                        if (event.element.isEqualNode(lane.event.element)) return false;
                        active++;
                        distinct |= !text.isBlank() && !lane.visibleText.isBlank()
                                && !text.equals(lane.visibleText);
                    }
                }
                dense |= active > MAX_LAYERS && distinct;
                if (free < 0) {
                    if (lanes.size() >= MAX_ANIMATION_LANES) return false;
                    free = lanes.size();
                    if (free != 0 && ++extra > MAX_EXTRA_WINDOWS) return false;
                    lanes.add(new Lane(event, text));
                } else {
                    lanes.set(free, new Lane(event, text));
                }
                if (free != 0) assignments.put(event, free);
            }
        }
        return dense && !assignments.isEmpty();
    }

    private static boolean validPosition(Element position, int id) {
        if (id == 0 || position == null || !attributes(position, POSITION)) return false;
        int ap = number(position, "ap"), ah = number(position, "ah"), av = number(position, "av");
        return ap >= 0 && ap <= 8 && ah >= 0 && ah <= 100 && av >= 0 && av <= 100;
    }

    private static boolean isPlainWindow(Element style) {
        return style != null && attributes(style, PLAIN_WINDOW)
                && (!style.hasAttribute("wfo") || number(style, "wfo") == 0)
                && number(style, "pd") == 0 && number(style, "sd") == 0
                && number(style, "ju") >= 0 && number(style, "ju") <= 2;
    }

    /** Null denotes an unsupported event; an empty string is a valid transparent layer. */
    private static String animationText(Element event, Map<Integer, Element> pens, Map<Integer, Element> styles) {
        Element style = styles.get(number(event, "ws"));
        if (!isPlainWindow(style) || event.hasAttribute("p")) return null;
        List<Element> sections = CaptionXml.children(event);
        if (sections.size() < 3) return null;
        Element first = sections.get(0), last = sections.get(sections.size() - 1);
        Element marker = pens.get(number(first, "p"));
        if (marker == null || !"#A0AAB4".equalsIgnoreCase(marker.getAttribute("fc"))
                || number(marker, "fo") != 0 || number(marker, "bo") != 0
                || !first.getAttribute("p").equals(last.getAttribute("p"))
                || !"\u200b".equals(first.getTextContent()) || !"\u200b".equals(last.getTextContent())) return null;
        StringBuilder text = new StringBuilder();
        if (visibleSections(event, pens, false, text) < 0) return null;
        return text.toString().replace("\u200b", "").replace('\u00a0', ' ').strip();
    }

    private static int groupEnd(List<Event> events, int start) {
        Event first = events.get(start);
        int end = start + 1;
        while (end < events.size() && events.get(end).start == first.start
                && events.get(end).end == first.end) end++;
        return end;
    }

    private static boolean nonOverlappingGroups(List<Event> events) {
        long previousEnd = -1;
        for (int i = 0; i < events.size();) {
            Event first = events.get(i);
            if (first.start < previousEnd) return false;
            previousEnd = first.end;
            i = groupEnd(events, i);
        }
        return true;
    }

    private static boolean isLayerGroup(List<Event> group, Map<Integer, Element> pens, Map<Integer, Element> styles) {
        Element first = group.get(0).element;
        String text = first.getTextContent(), styleId = first.getAttribute("ws");
        Element style = styles.get(number(first, "ws"));
        if (group.size() == 2 && isPlainWindow(style)
                && isShadowOutlinePair(first, group.get(1).element, pens)) return true;
        // No roll-up style or window decoration repeated behind every layer.
        if (style == null || style.hasAttribute("mh") || style.hasAttribute("ws")
                || (style.hasAttribute("wbt") && !"0".equals(style.getAttribute("wbt")))
                || !"0".equals(style.getAttribute("wfo")) || text.isBlank()) return false;
        for (int i = 0; i < group.size(); i++) {
            Element event = group.get(i).element;
            if (!text.equals(event.getTextContent()) || !styleId.equals(event.getAttribute("ws"))) return false;
            if (!hasVisiblePen(event, pens, i > 0)) return false;
            // Do not turn a repeated identical event into an extra painted layer.
            for (int previous = 0; previous < i; previous++)
                if (event.isEqualNode(group.get(previous).element)) return false;
        }
        return true;
    }

    /**
     * A progressive caption can paint the drop shadow and the outline of the same text as two
     * events. Sharing a native window lets one effect replace the other on each word reveal.
     * Equal final text alone does not imply equal timing, so every section must match.
     */
    private static boolean isShadowOutlinePair(Element shadow, Element outline, Map<Integer, Element> pens) {
        if (!shadow.getAttribute("ws").equals(outline.getAttribute("ws"))
                || shadow.hasAttribute("p") || outline.hasAttribute("p")) return false;
        int duration = number(shadow, "d"), previousTime = 0;
        boolean painted = false;
        Node outlineNode = outline.getFirstChild();
        for (Node shadowNode = shadow.getFirstChild(); shadowNode != null; shadowNode = shadowNode.getNextSibling()) {
            if (!(shadowNode instanceof Element lowerSection) || !(outlineNode instanceof Element upperSection)
                    || !isMatchingTimedSection(lowerSection, upperSection)) return false;
            outlineNode = outlineNode.getNextSibling();
            int time = lowerSection.hasAttribute("t") ? number(lowerSection, "t") : 0;
            if (time < previousTime || time >= duration) return false;
            previousTime = time;
            // Unstyled zero-width breaks carry no effect.
            if (!lowerSection.hasAttribute("p") && !upperSection.hasAttribute("p")
                    && "\u200b".equals(lowerSection.getTextContent())) continue;
            Element lower = pens.get(number(lowerSection, "p")), upper = pens.get(number(upperSection, "p"));
            int opacity = visible(lower, true);
            if (opacity < 0 || visible(upper, true) != opacity) return false;
            if (opacity == 0) {
                // Transparent spacers must use the same pen in both layers.
                if (lower != upper) return false;
                continue;
            }
            if (!isShadowOutlinePens(lower, upper)) return false;
            painted = true;
        }
        // Only progressive reveals (a section after the start) need separate windows.
        return painted && previousTime > 0 && outlineNode == null;
    }

    private static boolean isMatchingTimedSection(Element lower, Element upper) {
        return "s".equals(lower.getTagName()) && "s".equals(upper.getTagName())
                && attributes(lower, TIMED_SECTION) && attributes(upper, TIMED_SECTION)
                && lower.hasAttribute("t") == upper.hasAttribute("t")
                && lower.getAttribute("t").equals(upper.getAttribute("t"))
                && lower.getTextContent().equals(upper.getTextContent())
                && CaptionXml.children(lower).isEmpty() && CaptionXml.children(upper).isEmpty();
    }

    /** The pens may differ only in their id and edge type. */
    private static boolean isShadowOutlinePens(Element shadow, Element outline) {
        if (number(shadow, "et") != EDGE_DROP_SHADOW || number(outline, "et") != EDGE_UNIFORM
                || !attributes(shadow, LAYER_PEN) || !attributes(outline, LAYER_PEN)) return false;
        for (String key : LAYER_PEN) {
            if (!key.equals("id") && !key.equals("et")
                    && !shadow.getAttribute(key).equals(outline.getAttribute(key))) return false;
        }
        return true;
    }

    private static boolean hasVisiblePen(Element event, Map<Integer, Element> pens, boolean upper) {
        List<Element> sections = CaptionXml.children(event);
        if (sections.isEmpty()) return visible(pens.get(number(event, "p")), upper) > 0;
        return visibleSections(event, pens, upper, null) > 0;
    }

    /** Return -1 for unsupported sections, 0 for transparent, or 1 for visible.
     * When collecting animation text, also validate the narrower animation pen format. */
    private static int visibleSections(Element event, Map<Integer, Element> pens,
                                       boolean upper, StringBuilder text) {
        if (event.hasAttribute("p")) return -1;
        int visible = 0;
        for (Node node = event.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() == Node.TEXT_NODE) {
                if (!"\u200b".equals(node.getNodeValue())) return -1;
                continue;
            }
            if (!(node instanceof Element section) || !section.getTagName().equals("s")
                    || !attributes(section, SECTION) || !CaptionXml.children(section).isEmpty()) return -1;
            if (!section.hasAttribute("p") && "\u200b".equals(section.getTextContent())) continue;
            Element pen = pens.get(number(section, "p"));
            int opacity = visible(pen, upper);
            if (opacity < 0 || (text != null && !attributes(pen, LAYER_PEN))) return -1;
            if (opacity > 0) {
                visible = 1;
                if (text != null) text.append(section.getTextContent());
            }
        }
        return visible;
    }

    private static int visible(Element pen, boolean upper) {
        if (pen == null || pen.hasAttribute("p")) return -1;
        int opacity = number(pen, "fo"), background = number(pen, "bo");
        return opacity < 0 || opacity > 255 || background < 0 || background > 255
                || (upper && background != 0) ? -1 : opacity;
    }

    private static int number(Element element, String name) {
        return CaptionXml.integer(element.getAttribute(name), -1);
    }
}
