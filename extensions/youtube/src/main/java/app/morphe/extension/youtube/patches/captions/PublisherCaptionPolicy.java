/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.youtube.patches.captions;

import android.text.Spanned;
import androidx.annotation.Nullable;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A track-level decision, independent of user appearance and the current frame. */
public final class PublisherCaptionPolicy {
    enum ProtectedLine { INSTANCE }
    enum Authority { PLAIN, AUTHORED, UNRESOLVED }

    // Visual fields read by this classifier. Avoid copying arbitrary XML attributes down a long chain.
    private static final Set<String> VISUAL_ATTRIBUTES = Set.of("fs", "fo", "bo", "et", "fc", "bc",
            "sz", "b", "i", "u", "of", "rb", "hg", "ec", "ap", "ah", "av", "rc", "cc",
            "ju", "pd", "sd", "wfo", "wbt", "wfc");

    private static final ThreadLocal<Boolean> parsing = new ThreadLocal<>();

    private PublisherCaptionPolicy() {}

    static void resetParsing() { parsing.remove(); }

    static Authority capture(Document document, boolean automatic) {
        resetParsing();
        Authority authority = classify(document, automatic);
        if (authority != Authority.PLAIN) parsing.set(true);
        return authority;
    }

    public static boolean isParsingProtectedTrack() { return Boolean.TRUE.equals(parsing.get()); }

    static boolean protectsText(CharSequence text) {
        return text instanceof Spanned spans && spans.getSpanStart(ProtectedLine.INSTANCE) >= 0;
    }

    static float scale(float size, int percentage, boolean protectedTrack) {
        return protectedTrack ? size : CaptionViewportPolicy.scaleFontSize(size, percentage);
    }

    /** Only referenced definitions count. Default SRV3 encoding alone is not authored styling. */
    private static Authority classify(@Nullable Document document, boolean automatic) {
        if (automatic || document == null) return Authority.PLAIN;
        Element root = document.getDocumentElement();
        if (root == null || !"timedtext".equals(root.getTagName()) || !"3".equals(root.getAttribute("format"))) return Authority.PLAIN;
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
                if (map == null || !definition.hasAttribute("id")) continue;
                String id = definition.getAttribute("id");
                String parent = definition.getTagName().equals("pen") ? "p" : definition.getTagName();
                // Keep ambiguous or forward references in the table so only tracks using them fall back.
                final boolean unsupported = map.containsKey(id)
                        || definition.hasAttribute(parent) && !map.containsKey(definition.getAttribute(parent));
                map.put(id, unsupported ? null : definition);
            }
        }
        if (body == null) return Authority.PLAIN;
        boolean timed = false;
        Set<String> usedPens = new HashSet<>(), usedPositions = new HashSet<>(), usedStyles = new HashSet<>();
        Map<String, Element> windows = new HashMap<>();
        for (Element event : CaptionXml.children(body)) {
            if ("w".equals(event.getTagName())) {
                windows.put(reference(event, "id", "0"), event);
                continue;
            }
            if (!"p".equals(event.getTagName())) continue;
            Element window = windows.get(reference(event, "w", "0"));
            Element placement = window == null ? event : window;
            boolean hasText = false;
            String paragraphPen = reference(event, "p", window == null ? "0" : reference(window, "p", "0"));
            for (Node node = event.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element segment && "s".equals(segment.getTagName())) {
                    if (segment.getTextContent().isEmpty()) continue;
                    hasText = true;
                    usedPens.add(reference(segment, "p", paragraphPen));
                    if (!timed && number(segment, "t", 0) > 0) timed = true;
                } else if ((node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE)
                        && !node.getNodeValue().isEmpty()) {
                    hasText = true;
                    usedPens.add(paragraphPen);
                } else if (node instanceof Element other && !other.getTextContent().isEmpty()) {
                    hasText = true;
                }
            }
            if (hasText) {
                usedPositions.add(reference(placement, "wp", "0"));
                usedStyles.add(reference(placement, "ws", "0"));
            }
        }
        Authority pen = styledDefinitions(pens, usedPens, "p");
        Authority position = styledDefinitions(positions, usedPositions, "wp");
        Authority style = styledDefinitions(styles, usedStyles, "ws");
        if (pen == Authority.UNRESOLVED || position == Authority.UNRESOLVED || style == Authority.UNRESOLVED) {
            return Authority.UNRESOLVED;
        }
        return timed || pen == Authority.AUTHORED || position == Authority.AUTHORED || style == Authority.AUTHORED
                ? Authority.AUTHORED : Authority.PLAIN;
    }

    private static String reference(Element element, String attribute, String fallback) {
        return element.hasAttribute(attribute) ? element.getAttribute(attribute) : fallback;
    }

    private static Authority styledDefinitions(Map<String, Element> definitions, Set<String> used, String kind) {
        // Resolve effective values, not an overridden attribute on an unused parent.
        List<Integer> previous = null;
        boolean styled = false;
        Map<String, Map<String, String>> resolved = new HashMap<>();
        ArrayDeque<Element> chain = new ArrayDeque<>();
        for (String id : used) {
            // An undefined implicit default is ordinary SRV3. Explicit missing parents are unsupported.
            if ("0".equals(id) && !definitions.containsKey(id)) continue;
            String ancestor = id;
            while (ancestor != null && !resolved.containsKey(ancestor)) {
                Element element = definitions.get(ancestor);
                if (element == null) return Authority.UNRESOLVED;
                chain.push(element);
                ancestor = element.hasAttribute(kind) ? element.getAttribute(kind) : null;
            }
            Map<String, String> attributes = ancestor == null ? Map.of() : resolved.get(ancestor);
            while (!chain.isEmpty()) {
                Element element = chain.pop();
                Map<String, String> inherited = attributes;
                var attrs = element.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    var attr = attrs.item(i);
                    if (!VISUAL_ATTRIBUTES.contains(attr.getNodeName())) continue;
                    if (attributes == inherited) attributes = new HashMap<>(inherited);
                    attributes.put(attr.getNodeName(), attr.getNodeValue());
                }
                resolved.put(element.getAttribute("id"), attributes);
            }
            if (styled) continue;
            if (switch (kind) {
                case "p" -> styledPen(attributes);
                case "wp" -> styledPosition(attributes);
                default -> styledWindow(attributes);
            }) {
                styled = true;
                continue;
            }
            // Even otherwise neutral settings can encode an authored transition.
            // Compare effective visual values, not definition IDs or white aliases.
            List<Integer> current = switch (kind) {
                case "p" -> List.of(number(attributes, "bo", 255), number(attributes, "et", 0));
                // All other coordinates have already been checked by styledPosition.
                case "wp" -> List.of(number(attributes, "av", 100));
                default -> List.of();
            };
            if (previous != null && !previous.equals(current)) styled = true;
            previous = current;
        }
        return styled ? Authority.AUTHORED : Authority.PLAIN;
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
