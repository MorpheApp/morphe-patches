/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4722
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;

/** Remove orphan ASR append events from unambiguous rolling windows. */
final class TranslatedRollingCaptionPolicy {
    private static final Set<String> APPEND_ATTRIBUTES = Set.of("t", "d", "w", "a");

    private TranslatedRollingCaptionPolicy() {}

    static byte[] repair(byte[] input, @Nullable Document doc) {
        if (doc == null) return input;
        try {
            Element head = null, body = null;
            for (Element child : CaptionXml.children(doc.getDocumentElement())) {
                if (child.getTagName().equals("head")) {
                    if (head != null) return input;
                    head = child;
                } else if (child.getTagName().equals("body")) {
                    if (body != null) return input;
                    body = child;
                }
            }
            if (head == null || body == null) return input;
            Map<String, String> styles = definitions(head, "ws", "mh");
            if (!styles.containsValue("2")) return input;
            Map<String, Window> windows = new HashMap<>();
            definitions(body, "w", "ws").forEach((id, style) -> {
                if ("2".equals(styles.get(style))) windows.put(id, new Window());
            });
            if (windows.isEmpty()) return input;

            for (Node node = body.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (!(node instanceof Element paragraph) || !paragraph.getTagName().equals("p")) continue;
                String id = paragraph.getAttribute("w");
                Window window = windows.get(id);
                // A late timestamp regression discards all proposals from just this window.
                if (window != null && !window.accept(Event.read(paragraph))) windows.remove(id);
            }

            boolean changed = false;
            for (Window window : windows.values()) {
                for (Element paragraph : window.removals) {
                    body.removeChild(paragraph);
                    changed = true;
                }
            }
            return changed ? CaptionXml.write(doc) : input;
        } catch (Exception ex) {
            Logger.printException(() -> "repair failure", ex);
            return input;
        }
    }

    /** Empty values disqualify missing attributes and duplicate IDs, even when both definitions agree. */
    private static Map<String, String> definitions(Element parent, String tag, String attribute) {
        Map<String, String> result = new HashMap<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element item) || !item.getTagName().equals(tag)) continue;
            String id = item.getAttribute("id");
            if (!id.trim().isEmpty()) result.merge(id, item.getAttribute(attribute), (old, next) -> "");
        }
        return result;
    }

    private record Event(Element element, long start, long end, boolean anchor, boolean newline) {
        @Nullable
        static Event read(Element element) {
            final long start = milliseconds(element.getAttribute("t"));
            final long duration = milliseconds(element.getAttribute("d"));
            if (start < 0 || duration <= 0) return null;
            String append = element.getAttribute("a");
            String text = element.getTextContent();
            final boolean anchor = (append.isEmpty() || append.equals("0")) && !text.trim().isEmpty();
            final boolean newline = append.equals("1") && text.equals("\n") && CaptionXml.attributes(element, APPEND_ATTRIBUTES)
                    && element.getElementsByTagName("*").getLength() == 0;
            return new Event(element, start, start + duration, anchor, newline);
        }

        private static long milliseconds(String digits) {
            if (digits.isEmpty() || digits.length() > 15) return -1;
            long time = 0;
            for (int i = 0; i < digits.length(); i++) {
                final int digit = digits.charAt(i) - '0';
                if (digit < 0 || digit > 9) return -1;
                time = time * 10 + digit;
            }
            return time;
        }
    }

    private static final class Window {
        private long previousStart = -1;
        @Nullable private Event anchor;
        private final List<Event> run = new ArrayList<>();
        private final List<Element> removals = new ArrayList<>();

        /** Untimed events terminate a run. Only a valid time can invalidate the window's chronology. */
        boolean accept(@Nullable Event event) {
            if (event != null) {
                if (event.start < previousStart) return false;
                previousStart = event.start;
                if (event.newline && anchor != null) {
                    run.add(event);
                    return true;
                }
                if (event.anchor && run.size() >= 2) {
                    Event first = run.get(0), last = run.get(run.size() - 1);
                    if (anchor.start < first.start && first.end == anchor.end && anchor.end <= event.start
                            && last.start < event.start && last.end > event.start) {
                        for (Event newline : run) removals.add(newline.element);
                    }
                }
            }
            run.clear();
            anchor = event != null && event.anchor ? event : null;
            return true;
        }
    }
}
