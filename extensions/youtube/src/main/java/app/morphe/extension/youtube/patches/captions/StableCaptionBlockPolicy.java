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
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;

/** Source-timed complete blocks; the renderer supplies the actual two-line capacity. */
final class StableCaptionBlockPolicy {
    static final int MAX_ATOMS = 20000, MAX_BLOCK_CHARS = 512;
    private static final int MAX_NATIVE_EVENTS = 80000;
    private static final long MAX_NATIVE_CUE_SAMPLES = 1000000;
    static final long MAX_PREVIEW_MS = 8000, MIN_DURATION_MS = 1500, MAX_GAP_MS = 2000;

    /**
     * Languages written without spaces between words, limited by characters instead of words.
     */
    private static final List<String> COMPACT_LANGUAGES = List.of("zh", "ja", "ko", "th", "lo", "km", "my");
    private static final int MAX_COMPACT_SOURCE_CHARS = 30;
    private static final int MAX_SOURCE_WORDS = 15;
    private static final int MAX_MULTI_ATOM_SOURCE_CHARS = 80;
    private static final Pattern HORIZONTAL_SPACES = Pattern.compile("[ \\t]+");
    private static final Pattern WORD_SEPARATORS = Pattern.compile("\\s+");

    interface Fit {
        boolean fits(String text);
    }

    interface Measure {
        Lines measure(String text, int width, boolean source);
    }

    record Lines(int count, int widest) {
        boolean fits(int width) {
            return count <= 2 && widest <= width;
        }
    }

    private record SourceRow(long firstAtomTime, long lastAtomTime, String text) {}

    private record ParagraphTiming(long start, long duration, int segments, int timedSegments,
                                   int distinctStarts, int firstAtom, int lastAtom, int newAtoms) {}

    record FitRejection(int from, int to, int limit, int measuredPrefixEnd, String reason) {}

    @SuppressWarnings("ClassCanBeRecord")
    static final class Block {
        final long start, end;
        final String text;
        final boolean fits;
        final int layoutWidth;
        final int sourceTarget;
        @Nullable final FitRejection rejection;

        Block(long start, long end, String text, boolean fits) {
            this(start, end, text, fits, 0, 0, null);
        }

        private Block(long start, long end, String text, boolean fits, int layoutWidth, int sourceTarget,
                      @Nullable FitRejection rejection) {
            this.start = start;
            this.end = end;
            this.text = text;
            this.fits = fits;
            this.layoutWidth = layoutWidth;
            this.sourceTarget = sourceTarget;
            this.rejection = rejection;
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
    private final List<SourceRow> sourceRows;
    private final List<ParagraphTiming> paragraphTimings;
    final boolean preserveNativeWindow;
    private final int[] characters;
    private final boolean[] boundaries;
    @Nullable
    private List<Block> sourcePlan;
    private boolean sourcePlanCompact;

    private StableCaptionBlockPolicy(List<Atom> atoms, List<SourceRow> sourceRows, boolean preserveNativeWindow) {
        this(atoms, sourceRows, preserveNativeWindow, List.of());
    }

    private StableCaptionBlockPolicy(List<Atom> atoms, List<SourceRow> sourceRows,
                                     boolean preserveNativeWindow, List<ParagraphTiming> paragraphTimings) {
        this.paragraphTimings = paragraphTimings;
        this.atoms = List.copyOf(atoms);
        this.sourceRows = List.copyOf(sourceRows);
        this.preserveNativeWindow = preserveNativeWindow;
        characters = new int[atoms.size() + 1];
        boundaries = new boolean[atoms.size() + 1];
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
        for (int i = 1; i < atoms.size(); i++) boundaries[i] = lines.isBoundary(offsets[i]);
    }

    /** Accept ordinary bottom-center authored captions, leaving special layouts native. */
    static StableCaptionBlockPolicy parseManual(Document document) {
        if (document == null) return null;
        for (String tag : List.of("wp", "ws")) {
            NodeList definitions = document.getElementsByTagName(tag);
            for (int i = 0; i < definitions.getLength(); i++) {
                Element e = (Element) definitions.item(i);
                if (!children(e).isEmpty()) return null;
                if (tag.equals("wp")) {
                    if (!attributes(e, "id", "ap", "ah", "av", "rc", "cc")
                            || !defaultValue(e, "ap", "7") || !defaultValue(e, "ah", "50")
                            || !defaultValue(e, "av", "100")) return null;
                } else if (!attributes(e, "id", "ju") || !defaultValue(e, "ju", "2")) return null;
            }
        }
        NodeList windows = document.getElementsByTagName("w");
        for (int i = 0; i < windows.getLength(); i++) {
            Element window = (Element) windows.item(i);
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
        return parse(document, false, true, false);
    }

    /** Uses native complete cue text for translation; word-reveal events do not become fragments. */
    @Nullable
    static StableCaptionBlockPolicy fromNative(StableCaptionBlocks.Timeline timeline,
                                               BooleanSupplier current) {
        List<Long> times = timeline.patch_getCaptionEventTimes();
        if (times.size() < 2 || times.size() > MAX_NATIVE_EVENTS) return null;
        List<Atom> atoms = new ArrayList<>();
        long cueSamples = 0;
        for (int i = 0; i < times.size() - 1; i++) {
            if ((i & 63) == 0 && !current.getAsBoolean()) return null;
            long start = times.get(i), end = times.get(i + 1);
            if (start < 0 || end <= start) return null;
            List<?> cues = timeline.patch_getOriginalCaptions(start);
            if (cues == null) return null;
            // Bound the actual visits. A single busy event does not imply
            // that every other event has the same number of windows.
            cueSamples += cues.size();
            if (cueSamples > MAX_NATIVE_CUE_SAMPLES) return null;
            Set<String> texts = new LinkedHashSet<>();
            int characters = 0;
            for (Object item : cues) {
                if (!(item instanceof StableCaptionBlocks.Cue cue) || !cue.patch_isCaptionVisible()) continue;
                CharSequence full = cue.patch_getOriginalCaptionFull();
                if (full == null) continue;
                if (full.length() > 4096) return null;
                String text = full.toString().replace("\ufeff", "").replaceAll("\\s+", " ");
                // Publisher padding can surround a cue. Inside the cue, U+200B can mark a word boundary.
                int left = 0, right = text.length();
                while (left < right && (text.charAt(left) == '\u200b' || Character.isWhitespace(text.charAt(left)))) {
                    left++;
                }
                while (right > left && (text.charAt(right - 1) == '\u200b' || Character.isWhitespace(text.charAt(right - 1)))) {
                    right--;
                }
                text = text.substring(left, right);
                if (!text.isEmpty() && texts.add(text)) {
                    characters += text.length() + (texts.size() == 1 ? 0 : 1);
                    if (characters > 4096) return null;
                }
            }
            String text = String.join(" ", texts);
            if (text.isEmpty()) continue;
            if (!atoms.isEmpty()) {
                Atom last = atoms.get(atoms.size() - 1);
                if (last.end == start && last.text.equals(text)) {
                    atoms.set(atoms.size() - 1, new Atom(last.start, end, text, true));
                    continue;
                }
            }
            if (atoms.size() >= MAX_ATOMS) return null;
            atoms.add(new Atom(start, end, text, true));
        }
        return atoms.isEmpty() ? null : new StableCaptionBlockPolicy(atoms, List.of(), false);
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean defaultValue(Element element, String name, String value) {
        return !element.hasAttribute(name) || element.getAttribute(name).equals(value);
    }

    static StableCaptionBlockPolicy parse(Document d) {
        return parse(d, false, false, true);
    }

    static StableCaptionBlockPolicy parseForStableBlocks(Document d, boolean verifiedWindowSchema) {
        return parseForStableBlocks(d, verifiedWindowSchema, false);
    }

    static StableCaptionBlockPolicy parseForStableBlocks(Document d, boolean verifiedWindowSchema,
                                                         boolean traceFit) {
        StableCaptionBlockPolicy strict = parse(d, false, false, true, traceFit);
        if (strict != null || d == null) return strict;
        NodeList windows = d.getElementsByTagName("w");
        if (windows.getLength() != 1) return null;
        Element window = (Element) windows.item(0);
        if (!attributes(window, "id", "t", "wp", "ws") || !children(window).isEmpty()) return null;
        if ((window.hasAttribute("wp") || window.hasAttribute("ws"))
                && (!verifiedWindowSchema || !compatibleWrapWindow(d, window))) return null;
        return parse(d, true, false, true, traceFit);
    }

    private static boolean compatibleWrapWindow(Document document, Element window) {
        if (window.hasAttribute("wp")) {
            Element position = windowDefinition(document, window, "wp");
            if (position == null || !attributes(position, "id", "ap", "ah", "av", "rc", "cc")
                    || !defaultValue(position, "av", "100")
                    || !defaultValue(position, "rc", "0") && !defaultValue(position, "rc", "2")
                    || !defaultValue(position, "cc", "0") && !defaultValue(position, "cc", "40")) return false;
            // Native bottom-center and the bottom-left two-row ASR window.
            if (!(defaultValue(position, "ap", "7") && defaultValue(position, "ah", "50"))
                    && !(position.getAttribute("ap").equals("6") && position.getAttribute("ah").equals("20")))
                return false;
        }
        if (!window.hasAttribute("ws")) return true;
        Element style = windowDefinition(document, window, "ws");
        // The verified native WS parser only consumes the fields below plus id. Other
        // attributes are ignored by that parser, so they cannot change the native cue.
        return style != null && !style.hasAttribute("ws")
                && (defaultValue(style, "mh", "0") || defaultValue(style, "mh", "2"))
                && (defaultValue(style, "ju", "2") || defaultValue(style, "ju", "0"))
                && defaultValue(style, "pd", "0") && defaultValue(style, "sd", "3")
                && !style.hasAttribute("wfc") && !style.hasAttribute("wfo")
                && !style.hasAttribute("wbt") && !style.hasAttribute("wbc");
    }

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
    static StableCaptionBlockPolicy parseSource(Document d) {
        return parse(d, true, false, false);
    }

    private static StableCaptionBlockPolicy parse(Document d, boolean source, boolean manual,
                                                  boolean measureSource) {
        return parse(d, source, manual, measureSource, false);
    }

    private static StableCaptionBlockPolicy parse(Document d, boolean source, boolean manual,
                                                  boolean measureSource, boolean traceFit) {
        try {
            if (d == null || d.getElementsByTagName("pen").getLength() != 0) return null;
            Element root = d.getDocumentElement(), body = null;
            for (Element e : children(root))
                if (e.getTagName().equals("body")) {
                    if (body != null) return null;
                    body = e;
                }
            if (body == null) return null;
            String window = manual ? "" : null;
            List<Atom> atoms = new ArrayList<>();
            List<SourceRow> sourceRows = new ArrayList<>();
            List<ParagraphTiming> timings = traceFit ? new ArrayList<>() : List.of();
            long previousParagraph = -1;
            boolean barrier = false;
            boolean preserveNativeWindow = false;
            for (Element e : children(body)) {
                if (e.getTagName().equals("w")) {
                    if (window != null && !window.isEmpty() || number(e, "t") != 0 || e.getAttribute("id").isEmpty())
                        return null;
                    window = e.getAttribute("id");
                    preserveNativeWindow = source && measureSource && (e.hasAttribute("wp") || e.hasAttribute("ws"));
                    measureSource = measureSource && (preserveNativeWindow || isCenteredSourceWindow(d, e));
                    continue;
                }
                if (window == null
                        || !e.getTagName().equals("p")
                        || !window.equals(e.getAttribute("w"))
                        || !attributes(e, "t", "d", "w", "a", "p")) return null;
                if (e.getAttribute("a").equals("1")) {
                    if (!e.getTextContent().equals("\n") || !children(e).isEmpty()) return null;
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
                    if (!add(atoms, start, start + duration,
                            e.getTextContent().replaceAll("[\\r\\n]+", " "), true, true)) return null;
                    continue;
                }
                int before = atoms.size();
                Atom previous = before == 0 ? null : atoms.get(before - 1);
                long previousOffset = -1;
                int timedSegments = 0, distinctStarts = 0;
                boolean first = true;
                StringBuilder whitespace = new StringBuilder();
                if (segments.isEmpty()) {
                    String text = e.getTextContent();
                    if (source) text = text.replaceAll("[\\r\\n]+", " ");
                    if (!add(atoms, start, start + duration, text, true, barrier))
                        return null;
                } else {
                    for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling())
                        if ((n.getNodeType() == Node.TEXT_NODE
                                        || n.getNodeType() == Node.CDATA_SECTION_NODE)
                                && !n.getTextContent().isBlank()) return null;
                    for (Element segment : segments) {
                        if (!segment.getTagName().equals("s")
                                || !children(segment).isEmpty()
                                || !attributes(segment, "t", "p", "ac")) return null;
                        long offset = segment.hasAttribute("t") ? number(segment, "t") : 0;
                        if (offset < 0 || offset < previousOffset || offset >= duration) return null;
                        if (traceFit) {
                            if (segment.hasAttribute("t")) timedSegments++;
                            if (offset != previousOffset) distinctStarts++;
                        }
                        previousOffset = offset;
                        String text = segment.getTextContent();
                        if (source) text = text.replaceAll("[\\r\\n]+", " ");
                        if (text.isBlank()) {
                            if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) return null;
                            whitespace.append(text);
                        } else {
                            if (!add(
                                    atoms,
                                    start + offset,
                                    start + duration,
                                    whitespace + text,
                                    first,
                                    first && barrier)) return null;
                            whitespace.setLength(0);
                            first = false;
                        }
                    }
                }
                int firstAtom = previous != null && previous != atoms.get(before - 1) ? before - 1 : before;
                if (traceFit && firstAtom < atoms.size()) {
                    timings.add(new ParagraphTiming(start, duration, segments.size(), timedSegments,
                            distinctStarts, firstAtom, atoms.size() - 1, atoms.size() - before));
                }
                if (measureSource) {
                    if (firstAtom < atoms.size()) {
                        String row = segments.isEmpty() ? e.getTextContent().strip()
                                : sourceRowText(segments);
                        if (!row.isEmpty()) {
                            sourceRows.add(new SourceRow(atoms.get(firstAtom).start,
                                    atoms.get(atoms.size() - 1).start, row));
                        }
                    }
                }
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
            return atoms.isEmpty() ? null : new StableCaptionBlockPolicy(atoms, sourceRows, preserveNativeWindow, timings);
        } catch (RuntimeException ex) {
            Logger.printException(() -> "parse failure", ex);
            return null;
        }
    }

    /** A centered source window uses the native horizontal capacity of the block window. */
    private static boolean isCenteredSourceWindow(Document document, Element window) {
        if (!window.hasAttribute("wp")) return true;
        NodeList positions = document.getElementsByTagName("wp");
        Element match = null;
        for (int i = 0; i < positions.getLength(); i++) {
            Element position = (Element) positions.item(i);
            if (window.getAttribute("wp").equals(position.getAttribute("id"))) {
                if (match != null) return false;
                match = position;
            }
        }
        return match != null && defaultValue(match, "ah", "50")
                && (!match.hasAttribute("ap") || switch (match.getAttribute("ap")) {
                    case "1", "4", "7" -> true;
                    default -> false;
                });
    }

    private static String sourceRowText(List<Element> segments) {
        StringBuilder row = new StringBuilder();
        for (Element segment : segments) row.append(segment.getTextContent());
        return row.toString().strip();
    }

    /**
     * @return False if the source is too complex for stable blocks.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean add(
            List<Atom> atoms,
            long time,
            long end,
            String text,
            boolean paragraph,
            boolean barrier) {
        if (text.length() > 4096 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0)
            return false;
        if (text.isBlank()) return true;
        if (!atoms.isEmpty()) {
            Atom last = atoms.get(atoms.size() - 1);
            // Overlapping source words.
            if (time < last.start) return false;
            if (paragraph
                    && !Character.isWhitespace(last.text.charAt(last.text.length() - 1))
                    && !Character.isWhitespace(text.charAt(0))
                    && ".,!?;:)]}".indexOf(text.charAt(0)) < 0) text = " " + text;
            if (time == last.start) {
                if (last.text.length() + text.length() > 4096) return false;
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
        StringBuilder s = new StringBuilder();
        for (int i = from; i < to; i++) s.append(atoms.get(i).text);
        String text = s.toString().strip();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\t' || (c == ' ' && i > 0 && text.charAt(i - 1) == ' ')) {
                return HORIZONTAL_SPACES.matcher(text).replaceAll(" ");
            }
        }
        return text;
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

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private boolean boundary(int at) {
        if (at >= atoms.size() || atoms.get(at).barrierBefore) return true;
        if (!boundaries[at]) return false;
        String raw = atoms.get(at).text;
        String next = raw.stripLeading();
        if (next.isEmpty()) return false;
        int first = next.codePointAt(0), type = Character.getType(first);
        return ".,!?;:)]}".indexOf(first) < 0
                && type != Character.END_PUNCTUATION
                && type != Character.FINAL_QUOTE_PUNCTUATION;
    }

    /**
     * Uses the same reading-time planner before either translation or screen measurement.
     * The plan is kept, since toggling captions can create a new session on the main thread.
     */
    synchronized List<Block> sourceBlocks(String language) {
        String code = Locale.forLanguageTag(language).getLanguage();
        final boolean compact = COMPACT_LANGUAGES.contains(code);
        if (sourcePlan == null || sourcePlanCompact != compact) {
            sourcePlan = plan(text -> (compact
                    ? text.codePointCount(0, text.length()) <= MAX_COMPACT_SOURCE_CHARS
                    : WORD_SEPARATORS.split(text).length <= MAX_SOURCE_WORDS), true);
            sourcePlanCompact = compact;
        }
        return sourcePlan;
    }

    List<Block> plan(Fit fit) {
        return plan(fit, false);
    }

    String traceSource() {
        return "atoms=" + atoms.size() + " sourceRows=" + sourceRows.size();
    }

    /** Keep the timing plan, then lay out each block against the source rows it spans. */
    List<Block> planDisplay(int limit, Measure measure) {
        return planDisplay(limit, limit, false, measure);
    }

    List<Block> planDisplay(int limit, int preferred, boolean automatic, Measure measure) {
        Fit compact = automatic && preferred < limit
                ? text -> measure.measure(text, preferred, false).fits(preferred) : null;
        List<Block> blocks = plan(text -> measure.measure(text, limit, false).fits(limit), false, compact, true);
        List<Block> display = new ArrayList<>(blocks.size());
        int[] widths = new int[automatic ? 0 : sourceRows.size()];
        int row = 0;
        for (Block block : blocks) {
            if (!block.fits) {
                display.add(block);
                continue;
            }
            if (automatic) {
                int width = automaticDisplayWidth(preferred, limit, w -> measure.measure(block.text, w, false));
                display.add(new Block(block.start, block.end, block.text, true, width, preferred, null));
                continue;
            }
            while (row < sourceRows.size() && sourceRows.get(row).lastAtomTime < block.start) row++;
            int target = 0;
            for (int i = row; i < sourceRows.size(); i++) {
                SourceRow sourceRow = sourceRows.get(i);
                if (sourceRow.firstAtomTime >= block.end) break;
                if (widths[i] == 0) widths[i] = Math.max(1, measure.measure(sourceRow.text, limit, true).widest);
                target = Math.max(target, widths[i]);
            }
            int width = displayWidth(block.text, target == 0 ? limit : Math.min(target, limit), limit, measure);
            display.add(new Block(block.start, block.end, block.text, true, width, target, null));
        }
        return List.copyOf(display);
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

    private static int displayWidth(String text, int target, int limit, Measure measure) {
        Lines natural = measure.measure(text, target, false);
        if (natural.fits(target)) {
            // Retain natural bounds when the same number of lines fits at that width.
            int intrinsic = Math.max(1, natural.widest);
            if (intrinsic < target && (natural.count == 1 || target == limit)) {
                Lines compact = measure.measure(text, intrinsic, false);
                if (compact.count == natural.count && compact.fits(intrinsic)) return intrinsic;
            }
            return target;
        }
        int low = target + 1, high = limit;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (measure.measure(text, middle, false).fits(middle)) high = middle;
            else low = middle + 1;
        }
        return low;
    }

    private List<Block> plan(Fit fit, boolean source) {
        return plan(fit, source, null, false);
    }

    private int fittingPrefix(int from, int limit, Fit fit) {
        int low = from + 1, high = limit, best = from;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (bounded(from, mid) && fit.fits(text(from, mid))) {
                best = mid;
                low = mid + 1;
            } else high = mid - 1;
        }
        return best;
    }

    private List<Block> plan(Fit fit, boolean source, @Nullable Fit compact, boolean readableDisplay) {
        int size = atoms.size();
        int[] next = new int[size];
        boolean[] supported = new boolean[size];
        FitRejection[] rejections = !source && !paragraphTimings.isEmpty() ? new FitRejection[size] : null;
        long[] shortfall = new long[size + 1];
        double[] cost = new double[size + 1];
        for (int from = size - 1; from >= 0; from--) {
            int limit = from + 1;
            while (limit < size
                    && !atoms.get(limit).barrierBefore
                    && atoms.get(limit).start - atoms.get(limit - 1).end <= MAX_GAP_MS
                    && bounded(from, limit + 1)) limit++;
            int best = fittingPrefix(from, limit, fit);
            // The longest fitting prefix often already fits the preferred width.
            int compactEnd = compact == null || best == from || compact.fits(text(from, best))
                    ? best : fittingPrefix(from, best - 1, compact);
            long bestShort = Long.MAX_VALUE;
            double bestCost = Double.POSITIVE_INFINITY;
            for (int to = from + 1; to <= best; to++) {
                if (!boundary(to)) continue;
                long duration = blockEnd(to) - atoms.get(from).start;
                if (duration <= 0 || source && duration > MAX_PREVIEW_MS) continue;
                String candidate = text(from, to);
                int chars = candidate.codePointCount(0, candidate.length());
                if (source && to > from + 1 && chars > MAX_MULTI_ATOM_SOURCE_CHARS) continue;
                long missing = durationCost(duration, readableDisplay) + shortfall[to];
                // Relative reading load, without a language-specific characters-per-second limit.
                int endingCost = readableDisplay ? phraseEndCost(candidate, to)
                        : Character.isLetterOrDigit(candidate.charAt(candidate.length() - 1)) ? 20 : 0;
                double value =
                        cost[to]
                                + chars * (double) chars * 1000 / duration
                                + 40
                                + (to > compactEnd ? 90 : 0)
                                + endingCost;
                if (missing < bestShort || (missing == bestShort && value < bestCost)) {
                    bestShort = missing;
                    bestCost = value;
                    next[from] = to;
                    supported[from] = true;
                }
            }
            if (next[from] == 0) {
                int to = from + 1;
                while (to < size && !boundary(to) && (!source
                        || !atoms.get(to).barrierBefore
                                && atoms.get(to).start - atoms.get(to - 1).end <= MAX_GAP_MS)) to++;
                if (rejections != null) {
                    String reason = best > from ? "noValidBoundaryInFittingPrefix"
                            : bounded(from, from + 1) ? "noMeasuredFit" : "lengthLimit";
                    rejections[from] = new FitRejection(from, to, limit, best, reason);
                }
                next[from] = to;
                bestShort = durationCost(blockEnd(to) - atoms.get(from).start, readableDisplay) + shortfall[to];
                bestCost = cost[to] + 40;
            }
            shortfall[from] = bestShort;
            cost[from] = bestCost;
        }
        List<Block> out = new ArrayList<>();
        for (int from = 0; from < size; from = next[from]) {
            Block b = block(from, next[from], supported[from]);
            if (b.fits && !fit.fits(b.text)) {
                b = block(from, next[from], false);
                if (rejections != null) {
                    rejections[from] = new FitRejection(from, next[from], next[from], from, "fitRecheck");
                }
            }
            if (rejections != null && rejections[from] != null) {
                b = new Block(b.start, b.end, b.text, false, 0, 0, rejections[from]);
            }
            out.add(b);
        }
        return List.copyOf(out);
    }

    private static long durationCost(long duration, boolean readableDisplay) {
        long missing = shortfall(duration);
        // Prefer removing the fastest flashes over spreading small deficits evenly.
        return readableDisplay ? missing * missing : missing;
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
                    case '.', '…', ',', ';', ':', '、', '，', '；', '：', '،', '؛' -> 45;
                    default -> 135;
                };
            }
            end -= Character.charCount(ch);
        }
        return 135;
    }

    /** Format structural diagnostics for one observed rejection, without retaining source XML. */
    String describeFitRejection(Block block, int width, Measure measure) {
        FitRejection rejected = block.rejection;
        if (rejected == null) return "reason=unavailable";
        Lines measured = measure.measure(block.text, width, false);
        StringBuilder result = new StringBuilder("reason=").append(rejected.reason)
                .append(" candidateStartMs=").append(block.start).append(" candidateEndMs=").append(block.end)
                .append(" rowPx=").append(width).append(" lines=").append(measured.count)
                .append(" widestPx=").append(measured.widest)
                .append(" exceedsLines=").append(measured.count > 2)
                .append(" exceedsWidth=").append(measured.widest > width)
                .append(" fittingPrefixAtoms=").append(rejected.measuredPrefixEnd - rejected.from)
                .append(" boundaryMs=[");
        int count = 0;
        for (int to = rejected.from + 1; to <= rejected.limit; to++) {
            if (!boundary(to) || !bounded(rejected.from, to)
                    || blockEnd(to) <= block.start) continue;
            if (count++ < 8) result.append(blockEnd(to)).append(',');
        }
        result.append("] boundaryCount=").append(count);
        int low = 0, high = paragraphTimings.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (paragraphTimings.get(mid).lastAtom < rejected.from) low = mid + 1;
            else high = mid;
        }
        count = 0;
        for (int i = low; i < paragraphTimings.size(); i++) {
            ParagraphTiming paragraph = paragraphTimings.get(i);
            if (paragraph.firstAtom >= rejected.to) break;
            if (count++ == 3) {
                result.append(" moreParagraphs=true");
                break;
            }
            result.append(" p={startMs=").append(paragraph.start)
                    .append(" durationMs=").append(paragraph.duration)
                    .append(" segments=").append(paragraph.segments)
                    .append(" timedSegments=").append(paragraph.timedSegments)
                    .append(" distinctSegmentStarts=").append(paragraph.distinctStarts)
                    .append(" atoms=").append(paragraph.lastAtom - paragraph.firstAtom + 1)
                    .append(" newAtoms=").append(paragraph.newAtoms).append('}');
        }
        return result.toString();
    }

    /** Native timeline template used only while source text or a bounded borrowed gap is active. */
    long templateTime(long time) {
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
        if (time < last.end) return last.start;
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

    static Block at(List<Block> blocks, long time) {
        int low = 0, high = blocks.size() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            Block b = blocks.get(mid);
            if (time < b.start) high = mid - 1;
            else if (time >= b.end) low = mid + 1;
            else return b;
        }
        return null;
    }

    /**
     * @return The time attribute, or -1 if it is missing or invalid.
     */
    private static long number(Element e, String key) {
        String s = e.getAttribute(key);
        return s.matches("[0-9]{1,10}") ? Long.parseLong(s) : -1;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean attributes(Element e, String... allowed) {
        List<String> keys = Arrays.asList(allowed);
        NamedNodeMap a = e.getAttributes();
        for (int i = 0; i < a.getLength(); i++)
            if (!keys.contains(a.item(i).getNodeName())) return false;
        return true;
    }
}
