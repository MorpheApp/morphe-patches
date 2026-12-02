/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5735
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionXml.children;

import androidx.annotation.Nullable;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Keep cue-wide presentation from the delivered translation without matching source words. */
final class TranslatedPublisherPenPolicy {
    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern NUMBER = Pattern.compile("\\d{1,9}");
    private static final Set<String> PEN_ATTRIBUTES =
            new HashSet<>(Arrays.asList("id", "fc", "fo", "bc", "bo", "fs", "et", "ec", "sz"));
    private static final Set<String> CUE_ATTRIBUTES = new HashSet<>(Arrays.asList("t", "d", "wp", "ws", "p"));

    private TranslatedPublisherPenPolicy() {}

    static Set<Integer> visiblePens(@Nullable Document document) {
        if (document == null) return Collections.emptySet();
        Element head = null, body = null;
        for (Element element : children(document.getDocumentElement())) {
            if (head == null && element.getTagName().equals("head")) head = element;
            else if (body == null && head != null && element.getTagName().equals("body")) body = element;
            else return Collections.emptySet();
        }
        if (head == null || body == null) return Collections.emptySet();

        Set<Integer> defined = new HashSet<>();
        Set<Integer> visible = new HashSet<>();
        for (Element element : children(head)) {
            if (element.hasChildNodes() || element.hasAttribute("p")) return Collections.emptySet();
            switch (element.getTagName()) {
                case "wp", "ws" -> { /* The native path keeps window position and style. */ }
                case "pen" -> {
                    int id = number(element, "id", -1);
                    if (id < 0 || !defined.add(id)) return Collections.emptySet();
                    // Zero is also the stock implicit pen.
                    if (id > 0 && isVisiblePen(element)) visible.add(id);
                }
                default -> { return Collections.emptySet(); }
            }
        }
        if (visible.isEmpty()) return Collections.emptySet();

        Set<Integer> used = new HashSet<>();
        long previousEnd = 0;
        for (Element cue : children(body)) {
            if (!cue.getTagName().equals("p") || !onlyAttributes(cue, CUE_ATTRIBUTES)) return Collections.emptySet();
            int start = number(cue, "t", -1);
            int duration = number(cue, "d", -1);
            long end = (long) start + duration;
            // Overlapping cues may be layers of a publisher effect.
            if (start < previousEnd || duration <= 0 || end > Integer.MAX_VALUE) return Collections.emptySet();
            previousEnd = end;
            int id = number(cue, "p", -1);
            Node onlyChild = cue.getFirstChild();
            if (onlyChild == cue.getLastChild() && onlyChild instanceof Element segment
                    && segment.getTagName().equals("s") && segment.getAttributes().getLength() == 1
                    && segment.hasAttribute("p") && children(segment).isEmpty()) {
                // A single explicit segment can cover the entire cue too.
                int segmentPen = number(segment, "p", -1);
                if (cue.hasAttribute("p") && id != segmentPen) return Collections.emptySet();
                id = segmentPen;
            } else {
                for (Node node = onlyChild; node != null; node = node.getNextSibling()) {
                    if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) continue;
                    // An untimed segment without its own pen inherits the paragraph's pen.
                    if (!(node instanceof Element child) || !child.getTagName().equals("s")
                            || child.hasAttributes() || !children(child).isEmpty()) return Collections.emptySet();
                }
            }
            if (visible.contains(id)) used.add(id);
        }
        return used;
    }

    private static boolean isVisiblePen(Element pen) {
        if (!onlyAttributes(pen, PEN_ATTRIBUTES)) return false;
        int foreground = color(pen, "fc");
        int background = color(pen, "bc");
        int opacity = number(pen, "fo", 255);
        int backgroundOpacity = number(pen, "bo", 255);
        int font = number(pen, "fs", 0);
        int edge = number(pen, "et", 0);
        int edgeColor = color(pen, "ec");
        // Keep the visibility guard for dark/invisible pens and near-transparent padding.
        return foreground != -2 && foreground != 0 && background != -2
                && opacity >= 128 && opacity <= 255 && backgroundOpacity >= 0 && backgroundOpacity <= 255
                && !(foreground > 0 && foreground == background && backgroundOpacity >= opacity)
                && font >= 0 && font <= 7 && font != 4 && edge >= 0 && edge <= 4
                && edgeColor != -2 && (edge == 0 || edgeColor >= 0)
                && number(pen, "sz", 100) == 100;
    }

    private static boolean onlyAttributes(Element element, Set<String> allowed) {
        var attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            if (!allowed.contains(attributes.item(i).getNodeName())) return false;
        }
        return true;
    }

    private static int color(Element element, String attribute) {
        if (!element.hasAttribute(attribute)) return -1;
        String value = element.getAttribute(attribute);
        return COLOR.matcher(value).matches() ? Integer.parseInt(value.substring(1), 16) : -2;
    }

    private static int number(Element element, String attribute, int fallback) {
        return element.hasAttribute(attribute) ? parseNumber(element.getAttribute(attribute)) : fallback;
    }

    /** @return The non-negative number, or -1 if the value is not one. */
    static int parseNumber(String value) {
        return NUMBER.matcher(value).matches() ? Integer.parseInt(value) : -1;
    }
}
