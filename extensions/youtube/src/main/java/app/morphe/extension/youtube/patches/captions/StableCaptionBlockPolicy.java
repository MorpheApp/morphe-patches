/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionXml.children;

import androidx.annotation.Nullable;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;

/** Source-timed complete blocks; the renderer supplies the actual two-line capacity. */
final class StableCaptionBlockPolicy {
    static final int MAX_ATOMS = 20000, MAX_BLOCK_CHARS = 512;
    // A standalone source segment is already limited to this many UTF-16 units. Apply the same
    // allocation limit to an indivisible source segment.
    private static final int MAX_TEXT_UNITS = 4096;
    static final long MAX_PREVIEW_MS = 8000, MIN_DURATION_MS = 1500, MAX_GAP_MS = 2000;

    /**
     * Languages written without spaces between words, limited by characters instead of words.
     */
    private static final List<String> COMPACT_LANGUAGES = List.of("zh", "ja", "ko", "th", "lo", "km", "my");
    private static final int MAX_COMPACT_SOURCE_CHARS = 30;
    private static final int MAX_SOURCE_WORDS = 15;
    private static final int MAX_MULTI_ATOM_SOURCE_CHARS = 80;
    private static final Pattern LINE_BREAKS = Pattern.compile("[\\r\\n]+");
    private static final Pattern WORD_SEPARATORS = Pattern.compile("\\s+");

    interface Fit {
        boolean fits(String text);
    }

    interface Measure {
        Lines measure(String text, int width);
    }

    record Lines(int count, int widest) {
        boolean fits(int width) {
            return count <= 2 && widest <= width;
        }
    }

    @SuppressWarnings("ClassCanBeRecord")
    static final class Block implements CaptionInterval {
        final long start, end;
        final String text;
        final boolean fits;
        final int layoutWidth;

        public long start() { return start; }
        public long end() { return end; }
        public String text() { return text; }

        Block(long start, long end, String text, boolean fits) {
            this(start, end, text, fits, 0);
        }

        private Block(long start, long end, String text, boolean fits, int layoutWidth) {
            this.start = start;
            this.end = end;
            this.text = text;
            this.fits = fits;
            this.layoutWidth = layoutWidth;
        }
    }

    @SuppressWarnings("ClassCanBeRecord")
    private static final class Atom {
        final long start, end;
        final String text;
        final boolean barrierBefore;

        Atom(long start, long end, String text, boolean barrier) {
            this.start = start;
            this.end = end;
            this.text = text;
            this.barrierBefore = barrier;
        }
    }

    private final List<Atom> atoms;
    // Original source row starts. A linked run is indivisible for native fallback.
    private final int[] rows;
    private final int[] characters;
    private final byte[] cuts;
    private static final byte CLOSING = -2, AFTER_SPEAKER = -1, WORD = 1, SENTENCE = 2, SPEAKER = 3;
    final CaptionPhrasing phrasing;
    /** Whole-document evidence. Provider requests still use the original source rows. */
    final boolean nativeTiming;
    @Nullable private List<Block> sourcePlan;
    private boolean sourcePlanCompact, sourcePlanPaired;

    private StableCaptionBlockPolicy(List<Atom> atoms, List<Integer> rowStarts,
                                     CaptionPhrasing phrasing, boolean complete) {
        this.phrasing = phrasing;
        this.atoms = List.copyOf(atoms);
        rows = new int[rowStarts.size() + 1];
        for (int i = 0; i < rowStarts.size(); i++) rows[i] = rowStarts.get(i);
        rows[rows.length - 1] = atoms.size();
        characters = new int[atoms.size() + 1];
        cuts = new byte[atoms.size() + 1];
        int[] offsets = new int[atoms.size()];
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < atoms.size(); i++) {
            String raw = atoms.get(i).text;
            offsets[i] = text.length() + raw.length() - raw.stripLeading().length();
            text.append(raw);
            characters[i + 1] =
                    characters[i] + atoms.get(i).text.codePointCount(0, atoms.get(i).text.length());
        }
        BreakIterator lines = BreakIterator.getLineInstance(Locale.ROOT);
        lines.setText(text.toString());
        cuts[0] = cuts[atoms.size()] = WORD;
        for (int i = 1; i < atoms.size(); i++) {
            Atom atom = atoms.get(i);
            final int at = offsets[i];
            if (!atom.barrierBefore && !(lines.isBoundary(at) && canStartBlock(atom.text))) continue;
            if (at + 2 <= text.length() && text.charAt(at) == '>' && text.charAt(at + 1) == '>'
                    && (at + 2 == text.length() || Character.isWhitespace(text.charAt(at + 2)))) cuts[i] = SPEAKER;
            else if (afterSpeakerMarker(text, at)) cuts[i] = AFTER_SPEAKER;
            else if (endsSentence(atoms.get(i - 1).text)) cuts[i] = SENTENCE;
            else cuts[i] = WORD;
        }
        // Some translated rows begin with a separately timed closing mark. Its onset
        // is not a legal cut. Keep it with the preceding row for display ownership.
        for (int row = 1; row < rows.length - 1; row++) {
            final int i = rows[row];
            Atom a = atoms.get(i);
            if (cuts[i] != 0 || a.barrierBefore || atoms.get(i - 1).end < a.start) continue;
            String mark = a.text.strip();
            if (mark.codePointCount(0, mark.length()) == 1 && (!canStartBlock(mark)
                    || "。，、！？…؛،؟".indexOf(mark.codePointAt(0)) >= 0)) {
                cuts[i] = CLOSING;
                complete = false;
            }
        }
        nativeTiming = complete;
    }

    private static boolean afterSpeakerMarker(CharSequence text, int at) {
        while (at > 0 && Character.isWhitespace(text.charAt(at - 1))) at--;
        return at >= 2 && text.charAt(at - 1) == '>' && text.charAt(at - 2) == '>'
                && (at == 2 || Character.isWhitespace(text.charAt(at - 3)));
    }

    private static boolean endsSentence(String text) {
        for (int i = text.length(); i > 0;) {
            final int c = text.codePointBefore(i);
            i -= Character.charCount(c);
            if (Character.isWhitespace(c) || Character.getType(c) == Character.END_PUNCTUATION
                    || Character.getType(c) == Character.FINAL_QUOTE_PUNCTUATION || c == '"') continue;
            return ".!?…。！？؟".indexOf(c) >= 0;
        }
        return false;
    }

    /** Accept ordinary bottom-center authored captions, leaving special layouts native. */
    @Nullable
    static StableCaptionBlockPolicy parseManual(@Nullable Document document) {
        if (document == null) return null;
        // The manual reader accepts at most one window. Reject before resolving its definitions.
        NodeList windows = document.getElementsByTagName("w");
        if (windows.getLength() > 1) return null;
        for (String tag : List.of("wp", "ws")) {
            NodeList definitions = document.getElementsByTagName(tag);
            for (int i = 0; i < definitions.getLength(); i++) {
                Element e = (Element) definitions.item(i);
                if (!children(e).isEmpty()) return null;
                if (tag.equals("wp")) {
                    if (!attributes(e, "id", "ap", "ah", "av", "rc", "cc")
                            || !defaultValue(e, "ap", "7") || !defaultValue(e, "ah", "50")
                            || !defaultValue(e, "av", "100")
                            || !compatibleGrid(e)) return null;
                } else if (!attributes(e, "id", "ju") || !defaultValue(e, "ju", "2")) return null;
            }
        }
        if (windows.getLength() == 1) {
            Element window = (Element) windows.item(0);
            if (!attributes(window, "t", "id", "wp", "ws")) return null;
            for (String tag : List.of("wp", "ws")) {
                if (!window.hasAttribute(tag)) continue;
                NodeList definitions = document.getElementsByTagName(tag);
                int matches = 0;
                for (int j = 0; j < definitions.getLength(); j++)
                    if (window.getAttribute(tag).equals(((Element) definitions.item(j)).getAttribute("id"))) matches++;
                if (matches != 1) return null;
            }
        }
        return parse(document, true, CaptionPhrasing.UNKNOWN, false);
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean defaultValue(Element element, String name, String value) {
        return !element.hasAttribute(name) || element.getAttribute(name).equals(value);
    }

    @Nullable
    static StableCaptionBlockPolicy parseForStableBlocks(@Nullable Document d) {
        return parseForStableBlocks(d, CaptionPhrasing.UNKNOWN);
    }

    @Nullable
    static StableCaptionBlockPolicy parseForStableBlocks(@Nullable Document d, CaptionPhrasing phrasing) {
        return parse(d, false, phrasing, true);
    }

    /** Only the ordinary native two-row/40-column defaults are compatible with reflow. */
    private static boolean compatibleGrid(Element position) {
        return CaptionXml.isDefaultGrid(position.hasAttribute("rc") ? position.getAttribute("rc") : null,
                position.hasAttribute("cc") ? position.getAttribute("cc") : null);
    }

    private static boolean compatibleWrapWindow(Document document, Element window) {
        boolean asrGrid = false;
        if (window.hasAttribute("wp")) {
            Element position = windowDefinition(document, window, "wp");
            if (position == null || !attributes(position, "id", "ap", "ah", "av", "rc", "cc")
                    || !defaultValue(position, "av", "100")
                    || !compatibleGrid(position)) return false;
            if (position.getAttribute("ap").equals("6") && position.getAttribute("ah").equals("20")) {
                asrGrid = position.hasAttribute("av") && position.getAttribute("rc").equals("2")
                        && position.getAttribute("cc").equals("40");
            } else if (!defaultValue(position, "ap", "7") || !defaultValue(position, "ah", "50")) {
                return false;
            }
        }
        if (!window.hasAttribute("ws")) return true;
        Element style = windowDefinition(document, window, "ws");
        if (style == null) return false;
        // Automatic Arabic, including native translation, uses the same ASR grid but
        // right justification. A right-aligned window alone isn't evidence of that convention.
        if (style.getAttribute("ju").equals("1")) {
            return asrGrid && style.getAttribute("mh").equals("2") && style.getAttribute("sd").equals("3")
                    && attributes(style, "id", "mh", "ju", "sd");
        }
        // The verified native WS parser only consumes the fields below plus id. Other
        // attributes are ignored by that parser, so they cannot change the native cue.
        return !style.hasAttribute("ws")
                && (defaultValue(style, "mh", "0") || defaultValue(style, "mh", "2"))
                && (defaultValue(style, "ju", "2") || defaultValue(style, "ju", "0"))
                && defaultValue(style, "pd", "0") && defaultValue(style, "sd", "3")
                && !style.hasAttribute("wfc") && !style.hasAttribute("wfo")
                && !style.hasAttribute("wbt") && !style.hasAttribute("wbc");
    }

    @Nullable
    private static Element windowDefinition(Document document, Element window, String tag) {
        long id = number(window, tag);
        if (id <= 0 || id > Integer.MAX_VALUE || !window.getAttribute(tag).equals(Long.toString(id)))
            return null;
        Element match = null;
        NodeList definitions = document.getElementsByTagName(tag);
        for (int i = 0; i < definitions.getLength(); i++) {
            Element definition = (Element) definitions.item(i);
            long definitionId = number(definition, "id");
            // Native IDs are integers. Reject aliases that could shadow a definition.
            if (definitionId < 0 || definitionId > Integer.MAX_VALUE
                    || !definition.getAttribute("id").equals(Long.toString(definitionId))) return null;
            if (definitionId != id) continue;
            if (match != null || !children(definition).isEmpty()
                    || !definition.getParentNode().getNodeName().equals("head")
                    || definition.getParentNode().getParentNode() != document.getDocumentElement()) return null;
            match = definition;
        }
        return match;
    }

    /** Native ASR may contain untimed line wraps; retain its paragraph clock. */
    @Nullable
    static StableCaptionBlockPolicy parseSource(@Nullable Document d) {
        return parse(d, false, CaptionPhrasing.UNKNOWN, false);
    }

    @Nullable
    private static StableCaptionBlockPolicy parse(@Nullable Document d, boolean manual,
                                                  CaptionPhrasing phrasing, boolean requireOrdinaryWindow) {
        try {
            if (d == null || d.getElementsByTagName("pen").getLength() != 0) return null;
            Element root = d.getDocumentElement(), body = null;
            for (Element e : children(root))
                if (e.getTagName().equals("body")) {
                    if (body != null) return null;
                    body = e;
                }
            if (body == null) return null;
            boolean complete = false;
            String window = manual ? "" : null;
            List<Atom> atoms = new ArrayList<>();
            List<Integer> rowStarts = new ArrayList<>();
            long previousParagraph = -1;
            boolean barrier = false;
            for (Element e : children(body)) {
                if (e.getTagName().equals("w")) {
                    if (window != null && !window.isEmpty() || number(e, "t") != 0 || e.getAttribute("id").isEmpty())
                        return null;
                    // Bilingual playback needs the original cue clock even with Stable Blocks off.
                    // A nonstandard window can still supply translation input, but never a reflow.
                    if (!manual) {
                        final boolean ordinary = d.getElementsByTagName("w").getLength() == 1
                                && attributes(e, "id", "t", "wp", "ws") && children(e).isEmpty()
                                && compatibleWrapWindow(d, e);
                        if (!ordinary && requireOrdinaryWindow) return null;
                        complete = ordinary && e.hasAttribute("wp") && e.hasAttribute("ws");
                    }
                    window = e.getAttribute("id");
                    continue;
                }
                if (window == null
                        || !e.getTagName().equals("p")
                        || !window.equals(e.getAttribute("w"))
                        || !attributes(e, "t", "d", "w", "a", "p")) return null;
                if (e.getAttribute("a").equals("1")) {
                    complete = false;
                    if (manual || !e.getTextContent().equals("\n") || !children(e).isEmpty()) return null;
                    continue;
                }
                if (!e.getAttribute("a").isEmpty() && !e.getAttribute("a").equals("0")) return null;
                long start = number(e, "t"), duration = number(e, "d");
                if (start < 0
                        || start <= previousParagraph
                        || duration <= 0
                        || duration > 600000
                        || start > Long.MAX_VALUE - duration) return null;
                previousParagraph = start;
                List<Element> segments = children(e);
                if (segments.size() > 2048) return null;
                if (manual) {
                    if (e.hasAttribute("p") || e.hasAttribute("a")
                            || !atoms.isEmpty() && start < atoms.get(atoms.size() - 1).end) return null;
                    for (Element segment : segments)
                        if (!segment.getTagName().equals("s") || !children(segment).isEmpty()
                                || !attributes(segment, "t", "ac")
                                || segment.hasAttribute("t") && number(segment, "t") != 0) return null;
                    final int first = atoms.size();
                    if (!add(atoms, start, start + duration,
                            paragraphText(e), true, true, phrasing)) return null;
                    if (atoms.size() > first) rowStarts.add(first);
                    continue;
                }
                int before = atoms.size();
                Atom previous = before == 0 ? null : atoms.get(before - 1);
                // Overlapping expiry is normal for successive replacements in one window.
                // A nested interval, append, pen or any later reveal makes the entire track ineligible.
                if (complete && (e.hasAttribute("p") || previous != null && previous.end > start + duration))
                    complete = false;
                long previousOffset = -1;
                boolean first = true;
                if (segments.isEmpty()) {
                    String text = paragraphText(e);
                    if (!add(atoms, start, start + duration, text, true, barrier, phrasing))
                        return null;
                } else {
                    for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling())
                        if ((n.getNodeType() == Node.TEXT_NODE
                                        || n.getNodeType() == Node.CDATA_SECTION_NODE)
                                && !n.getTextContent().isBlank()) return null;
                    StringBuilder whitespace = new StringBuilder();
                    for (Element segment : segments) {
                        if (!segment.getTagName().equals("s")
                                || !children(segment).isEmpty()
                                || !attributes(segment, "t", "p", "ac")) return null;
                        long offset = segment.hasAttribute("t") ? number(segment, "t") : 0;
                        if (offset < 0 || offset < previousOffset || offset >= duration) return null;
                        if (offset != 0 || segment.hasAttribute("p")) complete = false;
                        previousOffset = offset;
                        String text = paragraphText(segment);
                        if (text.isBlank()) {
                            whitespace.append(text);
                        } else {
                            if (!add(
                                    atoms,
                                    start + offset,
                                    start + duration,
                                    whitespace.length() == 0 ? text : whitespace + text,
                                    first,
                                    first && barrier, phrasing)) return null;
                            whitespace.setLength(0);
                            first = false;
                        }
                    }
                }
                if (atoms.size() == before) complete = false;
                // A shared onset is one indivisible atom even when two source rows supplied it.
                if (atoms.size() > before && (previous == null || previous == atoms.get(before - 1)))
                    rowStarts.add(before);
                if (atoms.size() == before && !atoms.isEmpty()) {
                    Atom last = atoms.get(atoms.size() - 1);
                    if (last.start >= start) return null;
                    if (last.end > start)
                        atoms.set(
                                atoms.size() - 1,
                                new Atom(last.start, start, last.text, last.barrierBefore));
                    barrier = true;
                } else if (atoms.size() > before) {
                    barrier = false;
                }
            }
            return atoms.isEmpty() ? null : new StableCaptionBlockPolicy(atoms, rowStarts, phrasing, complete);
        } catch (RuntimeException ex) {
            Logger.printException(() -> "parse failure", ex);
            return null;
        }
    }

    /** Normalize native source wraps only in the working text. Leave the host document intact. */
    private static String paragraphText(Element element) {
        String text = element.getTextContent();
        return text.indexOf('\n') < 0 && text.indexOf('\r') < 0 ? text : LINE_BREAKS.matcher(text).replaceAll(" ");
    }

    /** @return False if the source is too complex for stable blocks. */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean add(
            List<Atom> atoms,
            long time,
            long end,
            String text,
            boolean paragraph,
            boolean barrier, CaptionPhrasing phrasing) {
        if (text.length() > MAX_TEXT_UNITS) return false;
        if (text.isBlank()) return true;
        if (!atoms.isEmpty()) {
            Atom last = atoms.get(atoms.size() - 1);
            // Overlapping source words.
            if (time < last.start) return false;
            if (paragraph
                    && !Character.isWhitespace(last.text.charAt(last.text.length() - 1))
                    && !Character.isWhitespace(text.charAt(0))
                    && !phrasing.unspacedJoin(last.text, text)
                    && ".,!?;:)]}".indexOf(text.charAt(0)) < 0) text = " " + text;
            if (time == last.start) {
                if (last.text.length() + text.length() > MAX_TEXT_UNITS) return false;
                atoms.set(
                        atoms.size() - 1,
                        new Atom(
                                time,
                                Math.max(end, last.end),
                                last.text + text,
                                last.barrierBefore));
                return true;
            }
        }
        if (atoms.size() >= MAX_ATOMS) return false;
        atoms.add(new Atom(time, end, text, barrier));
        return true;
    }

    private String text(int from, int to) {
        StringBuilder span = new StringBuilder();
        for (int i = from; i < to; i++) appendText(span, atoms.get(i).text);
        return span.toString().strip();
    }

    // Collapse horizontal whitespace as each piece arrives. Keep the trailing
    // separator in the buffer, since the next candidate extends this one.
    private static void appendText(StringBuilder span, String raw) {
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '\t') {
                if (span.length() > 0 && span.charAt(span.length() - 1) == ' ') continue;
                c = ' ';
            }
            span.append(c);
        }
    }

    private boolean bounded(int from, int to) {
        return atoms.get(to - 1).start - atoms.get(from).start <= MAX_PREVIEW_MS
                && characters[to] - characters[from] <= MAX_BLOCK_CHARS;
    }

    private Block block(int from, int to, boolean fits) {
        return new Block(atoms.get(from).start, blockEnd(to), text(from, to), fits);
    }

    private long blockEnd(int to) {
        long end = atoms.get(to - 1).end;
        if (to < atoms.size()) {
            Atom next = atoms.get(to);
            end =
                    !next.barrierBefore && next.start - end <= MAX_GAP_MS
                            ? next.start
                            : Math.min(end, next.start);
        }
        return end;
    }

    private static boolean canStartBlock(String raw) {
        String next = raw.stripLeading();
        if (next.isEmpty()) return false;
        int first = next.codePointAt(0), type = Character.getType(first);
        return ".,!?;:)]}".indexOf(first) < 0
                && type != Character.END_PUNCTUATION
                && type != Character.FINAL_QUOTE_PUNCTUATION;
    }

    /** Only the ordinary ASR soft wrap is replaceable. Never borrow another cue's text. */
    @Nullable
    String reflow(String text, boolean overflow) {
        if (text.isBlank() || text.length() > MAX_BLOCK_CHARS || text.indexOf('\r') >= 0) return null;
        final int split = text.indexOf('\n');
        if (split < 0) return overflow ? text : null;
        if (split == 0 || split != text.lastIndexOf('\n')) return null;
        String next = text.substring(split + 1);
        String right = next.stripLeading();
        if (right.isEmpty() || right.startsWith(">>") || "-–—[♪".indexOf(right.codePointAt(0)) >= 0) return null;
        String previous = text.substring(0, split);
        String left = previous.stripTrailing();
        if (left.isEmpty() || endsSentence(left) || left.endsWith(">>") || left.endsWith(":")
                || left.endsWith("]") || left.endsWith("♪")) return null;
        if (!canStartBlock(next)) {
            return next.length() == 1 && canStartBlock(previous) ? previous + next : null;
        }
        if (!canStartBlock(previous)) return null;
        if (phrasing.unspacedJoin(previous, next)) return overflow ? previous + next : null;
        String joined = text.replace('\n', ' ');
        return overflow || phrasing.binds(joined, split) ? joined : null;
    }

    /**
     * Groups translation input independently of presentation and screen measurements.
     * The plan is kept, since toggling captions can create a new session on the main thread.
     */
    List<Block> sourceBlocks(String language) {
        return sourceBlocks(language, true);
    }

    synchronized List<Block> sourceBlocks(String language, boolean paired) {
        String code = Locale.forLanguageTag(language).getLanguage();
        final boolean compact = COMPACT_LANGUAGES.contains(code);
        if (sourcePlan == null || sourcePlanCompact != compact || sourcePlanPaired != paired) {
            final int line = (compact ? MAX_COMPACT_SOURCE_CHARS : MAX_MULTI_ATOM_SOURCE_CHARS) / 2;
            var words = WORD_SEPARATORS.matcher("");
            sourcePlan = plan(text -> {
                if (compact) return text.codePointCount(0, text.length()) <= MAX_COMPACT_SOURCE_CHARS;
                words.reset(text);
                int count = 1;
                while (words.find()) {
                    if (words.end() < text.length() && ++count > MAX_SOURCE_WORDS) return false;
                }
                return true;
            }, paired ? line : 0);
            sourcePlanCompact = compact;
            sourcePlanPaired = paired;
        }
        return sourcePlan;
    }

    String traceSource() {
        return "atoms=" + atoms.size() + " sourceRows=" + (rows.length - 1);
    }

    /** Width bands keep neighboring two-line cues at a stable width. Keep one-line cues intact. */
    static int automaticDisplayWidth(int preferred, int limit, IntFunction<Lines> measure) {
        Lines target = measure.apply(preferred);
        if (target.count == 1 && target.fits(preferred)) {
            int step = Math.max(1, preferred / 8);
            int natural = Math.max(preferred / 2, (target.widest + step - 1) / step * step);
            if (natural <= 0 || natural >= preferred) return preferred;
            Lines intrinsic = measure.apply(natural);
            return intrinsic.count == 1 && intrinsic.fits(natural) ? natural : preferred;
        }
        if (target.fits(preferred)) return preferred;
        int expanded = CaptionViewportPolicy.expandedReadingWidth(preferred, limit);
        if (expanded < limit && measure.apply(expanded).fits(expanded)) return expanded;
        int middle = expanded + (limit - expanded) / 2;
        return middle > expanded && measure.apply(middle).fits(middle) ? middle : limit;
    }

    // A soft cadence in source time. Speed and viewport changes must not change provider keys.
    private static final long PAIR_HOLD_MS = 2000;
    private static final int CHANGE_COST = 40;
    private static final int PUNCTUATION_COST = 45;
    // Leave at least one reading interval on either side at 2x playback.
    private static final long MIN_SPLIT_SIDE_MS = 2 * MIN_DURATION_MS;
    private static final double MAX_SPLIT_LOAD_RATIO = 1.10;

    private static double readingCost(int chars, long duration) {
        return chars * (double) chars * 1000 / duration;
    }

    // Media time at risk of both roles wrapping. The translation and viewport are unknown.
    private static double wrappedTime(int chars, long duration, int line) {
        return duration * Math.min(1, Math.max(0, 2.0 * (chars - line) / line));
    }

    // Subdivide only inside one feasible source span. A later punctuation mark must not move
    // earlier mid-phrase cuts and change the translation of unrelated text.
    private int pairBoundary(int from, int to, int line, int[] next, List<Block> out) {
        final long start = atoms.get(from).start, duration = blockEnd(to) - start;
        final int chars = characters[to] - characters[from];
        if (chars <= line || duration < 2 * MIN_DURATION_MS) return to;
        double best = 0;
        int boundary = to;
        for (int i = from + 1; i < to; i++) {
            if (cuts[i] < SENTENCE) continue;
            final long left = atoms.get(i).start - start, right = duration - left;
            if (Math.min(left, right) < MIN_DURATION_MS) continue;
            final int first = characters[i] - characters[from], last = chars - first;
            final double saved = wrappedTime(chars, duration, line)
                    - wrappedTime(first, left, line) - wrappedTime(last, right, line);
            if (saved <= 0) continue;
            // A brief reply is sometimes worthwhile. Do not spend the same reading
            // opportunity twice by putting another quick change immediately next to it.
            if (left < PAIR_HOLD_MS && (right < PAIR_HOLD_MS
                    || !out.isEmpty() && start - out.get(out.size() - 1).start < PAIR_HOLD_MS)) continue;
            if (right < PAIR_HOLD_MS && to < next.length
                    && blockEnd(Math.abs(next[to])) - start - duration < PAIR_HOLD_MS) continue;

            final double extra = readingCost(first, left) + readingCost(last, right) - readingCost(chars, duration);
            double gain = CHANGE_COST * saved / PAIR_HOLD_MS - extra;
            if (cuts[i] != SPEAKER) gain -= CHANGE_COST / 2;
            if (Math.min(left, right) < PAIR_HOLD_MS) gain -= CHANGE_COST;
            if (gain > best) {
                best = gain;
                boundary = i;
            }
        }
        return boundary;
    }

    List<Block> plan(Fit fit) {
        return plan(fit, 0);
    }

    private List<Block> plan(Fit fit, int line) {
        final int count = atoms.size(), slots = Math.min(count + 1, MAX_BLOCK_CHARS + 1);
        int[] next = new int[count];
        double[] cost = new double[slots];
        long[] shortfall = new long[slots];
        StringBuilder span = new StringBuilder();
        int fallbackEnd = count;
        long fallbackShort = 0;
        double fallbackCost = 0;
        for (int from = count - 1; from >= 0; from--) {
            span.setLength(0);
            long bestShort = Long.MAX_VALUE;
            double bestCost = Double.POSITIVE_INFINITY;
            for (int to = from + 1; to <= count && bounded(from, to); to++) {
                Atom last = atoms.get(to - 1);
                if (to > from + 1 && (last.barrierBefore || last.start - atoms.get(to - 2).end > MAX_GAP_MS)) break;
                appendText(span, last.text);
                if (cuts[to] <= 0) continue;
                long duration = blockEnd(to) - atoms.get(from).start;
                if (duration <= 0 || duration > MAX_PREVIEW_MS) continue;
                final long missing = shortfall(duration) + shortfall[to % slots];
                if (missing > bestShort) continue;
                String candidate = span.toString().strip();
                int chars = candidate.codePointCount(0, candidate.length());
                if (to > from + 1 && chars > MAX_MULTI_ATOM_SOURCE_CHARS) break;
                // Waive the normal page charge at a timed reply, but never reward pulling
                // distant words forward to reach it. Exposure shortfall still takes priority.
                final boolean turn = cuts[to] == SPEAKER && atoms.get(to - 1).start - atoms.get(from).start <= PAIR_HOLD_MS;
                final double value = cost[to % slots] + readingCost(chars, duration) + (turn ? 0 : CHANGE_COST)
                        + (Character.isLetterOrDigit(candidate.charAt(candidate.length() - 1)) ? 20 : 0);
                if (missing < bestShort || value < bestCost) {
                    // Provider budgets grow monotonically. Only test a span that can win.
                    if (!fit.fits(candidate)) break;
                    bestShort = missing;
                    bestCost = value;
                    next[from] = to;
                }
            }
            if (next[from] == 0) {
                next[from] = -fallbackEnd;
                bestShort = shortfall(blockEnd(fallbackEnd) - atoms.get(from).start) + fallbackShort;
                bestCost = fallbackCost + CHANGE_COST;
            }
            shortfall[from % slots] = bestShort;
            cost[from % slots] = bestCost;
            if (cuts[from] > 0 || from > 0 && (atoms.get(from).barrierBefore
                    || atoms.get(from).start - atoms.get(from - 1).end > MAX_GAP_MS)) {
                fallbackEnd = from;
                fallbackShort = bestShort;
                fallbackCost = bestCost;
            }
        }
        List<Block> out = new ArrayList<>();
        for (int from = 0; from < count;) {
            final int to = Math.abs(next[from]);
            final boolean fits = next[from] > 0;
            // The search bounds provider context. Choose a natural internal change before
            // materializing requests. Both halves inherit the span's monotone source limits.
            if (line > 0 && fits && to > from + 1) {
                final int boundary = pairBoundary(from, to, line, next, out);
                if (boundary < to) {
                    out.add(block(from, boundary, true));
                    from = boundary;
                }
            }
            out.add(block(from, to, fits));
            from = to;
        }
        return List.copyOf(out);
    }

    private int rowAt(long time) {
        int lo = 0, hi = rows.length - 1;
        if (hi == 0 || time < atoms.get(0).start || time >= atoms.get(atoms.size() - 1).end) return -1;
        while (lo + 1 < hi) {
            final int mid = (lo + hi) >>> 1;
            if (atoms.get(rows[mid]).start <= time) lo = mid;
            else hi = mid;
        }
        return lo;
    }

    /**
     * A native handback can include a still-live row whose prefix a previous page
     * has retired. Only keep the continuing suffix of this exact source row.
     */
    int nativeSuffix(Block previous, Block current, long time, CharSequence row) {
        if (nativeTiming || !previous.fits || current.fits || previous.end != current.start
                || time < current.start || time >= current.end || row.length() > MAX_BLOCK_CHARS) return 0;
        final int source = rowAt(previous.start);
        if (source < 0 || source + 2 >= rows.length) return 0;
        final int first = rows[source], end = rows[source + 1];
        if (atoms.get(first).start == previous.start || atoms.get(end).start != current.start
                || atoms.get(end).barrierBefore || atoms.get(end - 1).end <= time
                || source + 3 < rows.length && time >= atoms.get(rows[source + 2]).start
                || characters[end] - characters[first] > MAX_BLOCK_CHARS) return 0;

        int at = 0, keep = 0;
        while (at < row.length() && Character.isWhitespace(row.charAt(at))) at++;
        for (int i = first; i < end; i++) {
            Atom atom = atoms.get(i);
            if (atom.start == previous.start) keep = at;
            String part = atom.text;
            if (i == first) part = part.stripLeading();
            if (i + 1 == end) part = part.stripTrailing();
            for (int k = 0; k < part.length(); k++) {
                if (at == row.length() || row.charAt(at++) != part.charAt(k)) return 0;
            }
        }
        while (at < row.length() && Character.isWhitespace(row.charAt(at))) at++;
        if (at != row.length() || keep == 0) return 0;
        while (keep < at && Character.isWhitespace(row.charAt(keep))) keep++;
        return keep < at ? keep : 0;
    }

    /**
     * Allocate reading time across the document. Bound each page by the onset span,
     * text length, measured fit and explicit source boundaries. Keep provider grouping
     * independent of geometry and playback speed.
     */
    List<Block> planDisplay(int limit, int preferred, boolean automatic, Measure measure) {
        if (nativeTiming) return List.of();
        Fit fit = text -> measure.measure(text, limit).fits(limit);
        Fit compact = automatic && preferred < limit
                ? text -> measure.measure(text, preferred).fits(preferred) : null;
        final int size = atoms.size();
        int best = size, compactEnd = size;
        int row = rows.length - 2, nativeEnd = size;
        StringBuilder span = new StringBuilder();
        int[] next = new int[size];
        long[] shortfall = new long[size + 1];
        double[] cost = new double[size + 1];
        for (int from = size - 1; from >= 0; from--) {
            // Native handback exposes a complete row, including any earlier words.
            // If that row cannot be fully planned, leave it intact, including linked punctuation.
            if (row > 0 && from < rows[row]) {
                if (next[rows[row]] != 0) nativeEnd = rows[row];
                row--;
            }
            if (cuts[from] <= 0 && !atoms.get(from).barrierBefore
                    && atoms.get(from).start - atoms.get(from - 1).end <= MAX_GAP_MS) continue;
            int end = from + 1;
            while (end < size && !atoms.get(end).barrierBefore
                    && atoms.get(end).start - atoms.get(end - 1).end <= MAX_GAP_MS
                    && bounded(from, end + 1)) {
                // Keep a timed reply separate when both turns have reading time.
                // A rapid exchange keeps its explicit >> markers on a shared page.
                if (cuts[end] == SPEAKER && atoms.get(end).start - atoms.get(from).start >= MIN_DURATION_MS
                        && next[end] > 0 && blockEnd(next[end]) - atoms.get(end).start >= MIN_DURATION_MS) break;
                end++;
            }
            best = fittingPrefix(from, end, best, fit);
            compactEnd = compact == null ? best : fittingPrefix(from, best, compactEnd, compact);
            span.setLength(0);
            long bestShort = Long.MAX_VALUE;
            double bestCost = Double.POSITIVE_INFINITY;
            for (int to = from + 1; to <= best; to++) {
                appendText(span, atoms.get(to - 1).text);
                // Use the same boundary in both directions. A hard source gap allows
                // the next page to start even when it begins with punctuation.
                if (to < size && next[to] == 0) continue;
                if (to < size && next[to] < 0 && Arrays.binarySearch(rows, to) < 0) continue;
                final long duration = blockEnd(to) - atoms.get(from).start;
                if (duration <= 0) continue;
                final long deficit = shortfall(duration);
                final long missing = deficit * deficit + shortfall[to];
                if (missing > bestShort) continue;
                String candidate = span.toString().strip();
                final int chars = candidate.codePointCount(0, candidate.length());
                final double value = cost[to] + readingCost(chars, duration) + CHANGE_COST
                        + (to > compactEnd ? 90 : 0) + phraseEndCost(candidate, to);
                if (missing < bestShort || missing == bestShort && value < bestCost) {
                    bestShort = missing;
                    bestCost = value;
                    next[from] = to;
                }
            }
            if (next[from] == 0) {
                final int to = nativeEnd;
                next[from] = -to;
                final long deficit = shortfall(blockEnd(to) - atoms.get(from).start);
                bestShort = deficit * deficit + shortfall[to];
                bestCost = cost[to] + CHANGE_COST;
            }
            shortfall[from] = bestShort;
            cost[from] = bestCost;
        }
        final int expanded = automatic ? CaptionViewportPolicy.expandedReadingWidth(preferred, limit) : limit;
        List<Block> out = new ArrayList<>();
        for (int from = 0; from < size;) {
            int to = Math.abs(next[from]);
            if (next[from] < 0) {
                // Consecutive native steps are one handback. Retain the same boundary
                // while the player continues to show the previously split source row.
                while (to < size && next[to] < 0 && !atoms.get(to).barrierBefore
                        && atoms.get(to).start <= atoms.get(to - 1).end) to = -next[to];
                out.add(new Block(atoms.get(from).start, blockEnd(to), "", false));
            } else {
                String value = text(from, to);
                final int width = automatic
                        ? automaticDisplayWidth(preferred, limit, w -> measure.measure(value, w))
                        : displayWidth(value, limit, measure);
                // Only split within this page. Both halves must fit the normal width bands.
                final int cut = automatic && width > expanded ? readingBreak(from, to) : from;
                if (cut > from) {
                    String left = text(from, cut);
                    String right = text(cut, to);
                    final int leftWidth = automaticDisplayWidth(preferred, limit, w -> measure.measure(left, w));
                    final int rightWidth = automaticDisplayWidth(preferred, limit, w -> measure.measure(right, w));
                    if (leftWidth <= expanded && rightWidth <= expanded) {
                        final long split = atoms.get(cut).start;
                        out.add(new Block(atoms.get(from).start, split, left, true, leftWidth));
                        out.add(new Block(split, blockEnd(to), right, true, rightWidth));
                        from = to;
                        continue;
                    }
                }
                out.add(new Block(atoms.get(from).start, blockEnd(to), value, true, width));
            }
            from = to;
        }
        return List.copyOf(out);
    }

    // Minimize the higher of the two reading rates relative to this page.
    private int readingBreak(int from, int to) {
        final long start = atoms.get(from).start, end = blockEnd(to);
        if (end - start < 2 * MIN_SPLIT_SIDE_MS) return from;
        final int chars = characters[to] - characters[from];
        double best = MAX_SPLIT_LOAD_RATIO * chars / (end - start);
        int cut = from;
        for (int i = from + 1; i < to; i++) {
            final long at = atoms.get(i).start;
            if (at - start < MIN_SPLIT_SIDE_MS || end - at < MIN_SPLIT_SIDE_MS || cuts[i] <= 0) continue;
            final int first = characters[i] - characters[from];
            final double peak = Math.max((double) first / (at - start), (double) (chars - first) / (end - at));
            if (peak >= best) continue;
            if (cuts[i] == WORD && phraseEndCost(atoms.get(i - 1).text.stripTrailing(), i) > PUNCTUATION_COST) continue;
            best = peak;
            cut = i;
        }
        return cut;
    }

    // Neighboring starts usually fill the same two lines up to the same word or
    // its predecessor. Use that endpoint only as a probe, never as a constraint.
    private int fittingPrefix(int from, int limit, int hint, Fit fit) {
        if (from >= limit || !bounded(from, from + 1)) return from;
        int low = from, high = limit + 1;
        final int probe = Math.min(limit, Math.max(from + 1, hint));
        if (fit.fits(text(from, probe))) {
            low = probe;
            if (low == limit || !fit.fits(text(from, low + 1))) return low;
            low++;
        } else {
            high = probe;
            if (high == from + 1 || fit.fits(text(from, high - 1))) return high - 1;
            high--;
        }
        while (low + 1 < high) {
            final int mid = (low + high) >>> 1;
            if (fit.fits(text(from, mid))) low = mid;
            else high = mid;
        }
        return low;
    }

    private static int displayWidth(String text, int limit, Measure measure) {
        Lines natural = measure.measure(text, limit);
        final int intrinsic = Math.max(1, natural.widest);
        if (intrinsic < limit && natural.fits(limit)) {
            Lines compact = measure.measure(text, intrinsic);
            if (compact.count == natural.count && compact.fits(intrinsic)) return intrinsic;
        }
        return limit;
    }

    private int phraseEndCost(String candidate, int nextAtom) {
        if (nextAtom == atoms.size() || atoms.get(nextAtom).barrierBefore) return 0;
        if (atoms.get(nextAtom).start - atoms.get(nextAtom - 1).end >= 250) return 0;
        int end = candidate.length();
        while (end > 0) {
            int ch = candidate.codePointBefore(end);
            int type = Character.getType(ch);
            if (type != Character.END_PUNCTUATION && type != Character.FINAL_QUOTE_PUNCTUATION
                    && ch != '"' && ch != '\'') {
                return switch (ch) {
                    case '!', '?', '。', '！', '？', '؟' -> 0;
                    case '.', '…', ',', ';', ':', '、', '，', '；', '：', '،', '؛' -> PUNCTUATION_COST;
                    default -> 135;
                };
            }
            end -= Character.charCount(ch);
        }
        return 135;
    }

    /** Native timeline template used only while source text or a bounded borrowed gap is active. */
    long templateTime(long time) {
        return templateTime(time, false);
    }

    long templateTime(long time, boolean gapOnly) {
        int low = 0, high = atoms.size() - 1, found = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (atoms.get(mid).start <= time) {
                found = mid;
                low = mid + 1;
            } else high = mid - 1;
        }
        if (found < 0) return -1;
        Atom last = atoms.get(found);
        if (time < last.end) return gapOnly ? -1 : last.start;
        if (found + 1 < atoms.size()) {
            Atom next = atoms.get(found + 1);
            if (!next.barrierBefore && next.start - last.end <= MAX_GAP_MS && time < next.start)
                return last.start;
        }
        return -1;
    }

    private static long shortfall(long duration) {
        return Math.max(0, MIN_DURATION_MS - duration);
    }

    @Nullable
    static Block at(List<Block> blocks, long time) {
        final int index = CaptionInterval.indexAt(blocks, time);
        return index < 0 ? null : blocks.get(index);
    }

    /**
     * @return The time attribute, or -1 if it is missing or invalid.
     */
    private static long number(Element e, String key) {
        String s = e.getAttribute(key);
        final int digits = s.length();
        if (digits == 0 || digits > 10) return -1;
        long value = 0;
        for (int i = 0; i < digits; i++) {
            final int digit = s.charAt(i) - '0';
            if (digit < 0 || digit > 9) return -1;
            value = value * 10 + digit;
        }
        return value;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean attributes(Element e, String... allowed) {
        return CaptionXml.attributes(e, Arrays.asList(allowed));
    }
}
