/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.youtube.patches.captions;

import android.text.Spanned;
import android.view.View;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A track-level decision, independent of user appearance and the current frame. */
public final class PublisherCaptionPolicy {
    enum ProtectedLine { INSTANCE }

    private static final ThreadLocal<Boolean> parsing = new ThreadLocal<>();

    private PublisherCaptionPolicy() {}

    static void resetParsing() { parsing.remove(); }

    static void capture(Document document, boolean automatic) {
        resetParsing();
        if (isStyledTrack(document, automatic)) parsing.set(true);
    }

    public static boolean isParsingProtectedTrack() { return Boolean.TRUE.equals(parsing.get()); }

    static boolean protects(Object cue) {
        return cue instanceof NativeCaptionFormatting.Cue nativeCue && nativeCue.patch_hasProtectedPublisherTrack();
    }

    static boolean protectsWindow(View view) {
        return view instanceof NativeCaptionFormatting.Window window && protects(window.patch_getStyledCue());
    }

    static boolean protectsText(CharSequence text) {
        return text instanceof Spanned spans && spans.getSpanStart(ProtectedLine.INSTANCE) >= 0;
    }

    static float scale(float size, int percentage, boolean protectedTrack) {
        return protectedTrack ? size : CaptionViewportPolicy.scaleFontSize(size, percentage);
    }

    /** Only referenced definitions count. Default SRV3 encoding alone is not authored styling. */
    static boolean isStyledTrack(Document document, boolean automatic) {
        if (automatic || document == null) return false;
        Element root = document.getDocumentElement();
        if (root == null || !"timedtext".equals(root.getTagName()) || !"3".equals(root.getAttribute("format"))) return false;
        Map<String, Element> pens = new HashMap<>(), positions = new HashMap<>(), styles = new HashMap<>();
        Element body = null;
        for (Element child : CaptionXml.children(root)) {
            if ("body".equals(child.getTagName())) body = child;
            if (!"head".equals(child.getTagName())) continue;
            for (Element definition : CaptionXml.children(child)) {
                Map<String, Element> map = switch (definition.getTagName()) {
                    case "pen" -> pens;
                    case "wp" -> positions;
                    case "ws" -> styles;
                    default -> null;
                };
                if (map != null && definition.hasAttribute("id")) map.put(definition.getAttribute("id"), definition);
            }
        }
        if (body == null) return false;
        Set<String> usedPens = new HashSet<>(), usedPositions = new HashSet<>(), usedStyles = new HashSet<>();
        Map<String, Element> windows = new HashMap<>();
        for (Element event : CaptionXml.children(body)) {
            if ("w".equals(event.getTagName())) {
                windows.put(reference(event, "id", "0"), event);
                continue;
            }
            if (!"p".equals(event.getTagName()) || event.getTextContent().isEmpty()) continue;
            Element window = windows.get(reference(event, "w", "0"));
            Element placement = window == null ? event : window;
            usedPositions.add(reference(placement, "wp", "0"));
            usedStyles.add(reference(placement, "ws", "0"));
            String paragraphPen = reference(event, "p", window == null ? "0" : reference(window, "p", "0"));
            for (Node node = event.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element segment && "s".equals(segment.getTagName())) {
                    if (segment.getTextContent().isEmpty()) continue;
                    usedPens.add(reference(segment, "p", paragraphPen));
                    if (number(segment, "t", 0) > 0) return true;
                } else if ((node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE)
                        && !node.getNodeValue().isEmpty()) {
                    usedPens.add(paragraphPen);
                }
            }
        }
        return styledDefinitions(pens, usedPens, "p") || styledDefinitions(positions, usedPositions, "wp")
                || styledDefinitions(styles, usedStyles, "ws");
    }

    private static String reference(Element element, String attribute, String fallback) {
        return element.hasAttribute(attribute) ? element.getAttribute(attribute) : fallback;
    }

    private static boolean styledDefinitions(Map<String, Element> definitions, Set<String> used, String kind) {
        // Resolve effective values, not an overridden attribute on an unused parent.
        List<Integer> previous = null;
        for (String id : used) {
            Map<String, String> attributes = new HashMap<>();
            Set<String> visited = new HashSet<>();
            while (visited.size() < 32 && visited.add(id)) {
                Element element = definitions.get(id);
                if (element == null) break;
                var attrs = element.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    var attr = attrs.item(i);
                    attributes.putIfAbsent(attr.getNodeName(), attr.getNodeValue());
                }
                if (!element.hasAttribute(kind)) break;
                id = element.getAttribute(kind);
            }
            if (attributes.isEmpty()) continue;
            if (switch (kind) {
                case "p" -> styledPen(attributes);
                case "wp" -> styledPosition(attributes);
                default -> styledWindow(attributes);
            }) return true;
            // Even otherwise neutral settings can encode an authored transition.
            // Compare effective visual values, not definition IDs or white aliases.
            List<Integer> current = switch (kind) {
                case "p" -> List.of(number(attributes, "bo", 255), number(attributes, "et", 0));
                // All other coordinates have already been checked by styledPosition.
                case "wp" -> List.of(number(attributes, "av", 100));
                default -> List.of();
            };
            if (previous != null && !previous.equals(current)) return true;
            previous = current;
        }
        return false;
    }

    private static boolean styledPen(Map<String, String> e) {
        int family = number(e, "fs", 0), alpha = number(e, "fo", 255);
        int backgroundAlpha = number(e, "bo", 0), edge = number(e, "et", 0);
        String foreground = e.getOrDefault("fc", ""), background = e.getOrDefault("bc", "");
        return family > 0 && family != 4 || number(e, "sz", 100) != 100
                || number(e, "b", 0) != 0 || number(e, "i", 0) != 0 || number(e, "u", 0) != 0
                || number(e, "of", 1) != 1 || number(e, "rb", 0) != 0 || number(e, "hg", 0) != 0
                || alpha < 254 || (!foreground.isEmpty() && !foreground.equalsIgnoreCase("#FFFFFF")
                        && !foreground.equalsIgnoreCase("#FEFEFE"))
                || (!background.isEmpty() && !background.equalsIgnoreCase("#000000"))
                // Stock black/transparent backgrounds and the default soft edge alone
                // are not enough to distinguish a plain uploaded subtitle.
                || (backgroundAlpha != 0 && backgroundAlpha != 192 && backgroundAlpha != 255)
                || (edge != 0 && edge != 4)
                || (e.containsKey("ec") && !e.get("ec").equalsIgnoreCase("#000000")
                        && !e.get("ec").equalsIgnoreCase("#222222"));
    }

    private static boolean styledPosition(Map<String, String> e) {
        return number(e, "ap", 7) != 7 || number(e, "ah", 50) != 50
                || (number(e, "av", 100) != 90 && number(e, "av", 100) != 100)
                || !CaptionXml.isDefaultGrid(e.get("rc"), e.get("cc"));
    }

    private static boolean styledWindow(Map<String, String> e) {
        return number(e, "ju", 2) != 2 || number(e, "pd", 0) != 0 || (number(e, "sd", 0) != 0 && number(e, "sd", 0) != 3)
                || number(e, "wfo", 0) > 0 || number(e, "wbt", 0) != 0
                || e.containsKey("wfc") && !e.get("wfc").equalsIgnoreCase("#000000");
    }

    private static int number(Element e, String name, int fallback) {
        return CaptionXml.integer(e.getAttribute(name), fallback);
    }

    private static int number(Map<String, String> e, String name, int fallback) {
        return CaptionXml.integer(e.get(name), fallback);
    }
}
