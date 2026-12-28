/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.parsers;

import androidx.annotation.Nullable;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.derive.LyricsRomanizer;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.romanizers.KanaRomanizer;
import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;
import app.morphe.extension.music.patches.lyrics.utils.TextTrim;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Parses Apple Music style TTML into lyric lines.
 *
 * <p>Aligned with the AMLL TypeScript parser ({@code @applemusic-like-lyrics/ttml}):
 * namespace-aware parsing, single-pass body scan, background vocals as lines,
 * agent-based duet/right-alignment, inline + sidecar translations/romanizations,
 * IoU romanization alignment, and Ruby annotation support.
 */
public final class TTMLParser {

    private static final Pattern TIME_UNIT = Pattern.compile("(-?\\d+(?:\\.\\d+)?)(ms|h|m|s)");
    private static final Pattern TIME_COLON = Pattern.compile(
            "^(?:(\\d+):)?(?:(\\d+):)?(\\d+(?:\\.\\d+)?)$");
    private static final Pattern TIME_SMPTE = Pattern.compile(
            "^(\\d+):(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)$");
    /** The frame rate SMPTE timecode counts in when the document does not state one. */
    private static final int DEFAULT_FRAME_RATE = 30;
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    private static final String INDEFINITE = "indefinite";

    private static final String NS_TTM = "http://www.w3.org/ns/ttml#metadata";
    private static final String NS_ITUNES = "http://music.apple.com/lyric-ttml-internal";
    private static final String NS_LRC_RED = "http://lrc.red/lyric-ttml-internal";
    private static final String NS_XML = "http://www.w3.org/XML/1998/namespace";
    private static final String NS_TTS = "http://www.w3.org/ns/ttml#styling";
    private static final String NS_AMLL = "http://www.example.com/ns/amll";
    // Canonical namespace; the legacy value is still read for older saved documents.
    private static final String NS_MORPHE = "https://morphe.software/ttml";
    private static final String NS_MORPHE_LEGACY = "http://morphe.app/lyrics";
    private static final String NS_COMPOSER = "https://composer.betterlyrics.org/ttml";
    private static final String NS_COMPOSER_LEGACY = "https://composer.boidu.dev/ttml";

    private static final Set<String> AMLL_EXCLUDED_KEYS = Set.of(
            "ncmMusicId", "qqMusicId", "spotifyId", "appleMusicId", "isrc", "ttmlAuthorGithub"
    );

    private static final Set<String> COMPOSER_EXCLUDED_KEYS = Set.of(
            "isrc", "songwriter", "songwriters", "ytVideoId", "language"
    );

    /** IoU minimum overlap threshold for romanization alignment. */
    private static final double MIN_IOU = 0.1;
    /** Fast-track tolerance: if start times differ by <=2ms, consider them aligned. */
    private static final long FAST_TRACK_MS = 2;
    private static final String AGENT_TYPE_PERSON = "person";
    private static final String AGENT_TYPE_GROUP = "group";
    private static final String AGENT_TYPE_OTHER = "other";

    private TTMLParser() {
    }

    private static HeadMetadata parseHeadMetadata(String ttml) {
        List<String> songwriters = new ArrayList<>();
        List<String> amllCredits = new ArrayList<>();
        List<String> morpheCredits = new ArrayList<>();
        List<String> standardCredits = new ArrayList<>();
        Map<String, AgentInfo> agentTypes = new HashMap<>();
        Map<String, List<RomajiSyllable>> sidecarRoman = new HashMap<>();
        Map<String, SidecarTranslation> sidecarTrans = new HashMap<>();
        String desc = null;
        String morpheSource = null;
        String morpheSourceUrl = null;
        int offsetMs = 0;

        try {
            XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
            factory.setNamespaceAware(true);
            XmlPullParser p = factory.newPullParser();
            p.setInput(new StringReader(ttml));

            boolean inHead = false;
            boolean inSongwriters = false;
            boolean inAgent = false;
            boolean inItunesMetadata = false;
            int songwritersDepth = 0;
            String agentId = null;
            String agentType = null;
            String agentName = null;

            int event = p.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String local = localName(p.getName());
                    if ("head".equals(local)) {
                        inHead = true;
                    } else if (inHead) {
                        if ("songwriters".equals(local)) {
                            inSongwriters = true;
                            songwritersDepth = 1;
                        } else if (inSongwriters) {
                            if ("songwriter".equals(local)) {
                                // readTextContent swallows the closing tag too, so counting this
                                // one would leave songwritersDepth above zero at
                                // </songwriters> and latch inSongwriters, which swallows
                                // the transliterations below.
                                String name = readTextContent(p);
                                if (!name.trim().isEmpty()) {
                                    songwriters.add(name.trim());
                                }
                            } else {
                                songwritersDepth++;
                            }
                        } else if ("meta".equals(local) && isMetaNamespace(p)) {
                            collectMetaCredit(p, amllCredits);
                        } else if ("agent".equals(local)) {
                            agentId = getAttr(p, NS_TTM, "id", "xml:id");
                            if (agentId != null) {
                                agentId = agentId.trim();
                                if (agentId.isEmpty()) {
                                    agentId = null;
                                }
                            }
                            agentType = getAttr(p, NS_TTM, "type", "ttm:type");
                            if (agentType == null || agentType.isBlank()) {
                                agentType = getAttr(p, null, "type", "type");
                            }
                            if (agentType == null || agentType.isBlank()) {
                                agentType = AGENT_TYPE_PERSON;
                            }
                            agentName = getAttr(p, NS_TTM, "name", "name");
                            if (agentName != null) {
                                agentName = agentName.trim();
                                if (agentName.isEmpty()) {
                                    agentName = null;
                                }
                            }
                            inAgent = true;
                        } else if (inAgent && "name".equals(local)) {
                            String name = readTextContent(p).trim();
                            // An explicit <ttm:name> always wins over inline agent text.
                            agentName = name.isEmpty() ? null : name;
                        } else if ("transliterations".equals(local)) {
                            collectSidecarTransliterations(p, sidecarRoman);
                        } else if ("translations".equals(local)) {
                            collectSidecarTranslations(p, sidecarTrans);
                        } else if ("itunesmetadata".equalsIgnoreCase(local)) {
                            inItunesMetadata = true;
                        } else if (inItunesMetadata && "audio".equals(local)) {
                            // <audio lyricOffset="0.940" role="base"/>: seconds every timing is late by.
                            String offset = getAttr(p, NS_ITUNES, "lyricOffset", null);
                            if (offset != null) {
                                try {
                                    offsetMs = (int) Math.round(Double.parseDouble(offset) * 1000);
                                } catch (NumberFormatException ex) {
                                    Logger.printDebug(() -> "Invalid TTML lyricOffset: " + offset, ex);
                                }
                            }
                        } else {
                            // Morphe metadata (non-standard); accept the legacy namespace too.
                            String ns = p.getNamespace();
                            if (NS_MORPHE.equals(ns) || NS_MORPHE_LEGACY.equals(ns)) {
                                switch (local) {
                                    case "source" -> {
                                        morpheSource = readTextContent(p).trim();
                                        if (morpheSource.isEmpty()) morpheSource = null;
                                    }
                                    case "sourceUrl" -> {
                                        morpheSourceUrl = readTextContent(p).trim();
                                        if (morpheSourceUrl.isEmpty()) morpheSourceUrl = null;
                                    }
                                    case "credits" -> {
                                        String credit = readTextContent(p).trim();
                                        if (!credit.isEmpty()) {
                                            morpheCredits.add(credit);
                                        }
                                    }
                                }
                            }

                            // Standard head fields have no model slot, so show them as credit lines.
                            switch (local) {
                                case "title" -> addStandardCredit(standardCredits, "Title", p);
                                case "artist" -> addStandardCredit(standardCredits, "Artist", p);
                                case "album" -> addStandardCredit(standardCredits, "Album", p);
                            }

                            if (desc == null && "desc".equals(local)) {
                                desc = readTextContent(p).trim();
                                if (desc.isEmpty()) desc = null;
                            }
                        }
                    }
                } else if (event == XmlPullParser.TEXT) {
                    // Some agents carry their name as inline text instead of a <ttm:name> child.
                    if (inAgent) {
                        String text = p.getText();
                        if (text != null) {
                            String trimmed = text.trim();
                            if (!trimmed.isEmpty() && agentName == null) {
                                agentName = trimmed;
                            }
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String local = localName(p.getName());
                    if ("head".equals(local)) {
                        inHead = false;
                    } else if (inSongwriters && "songwriters".equals(local)) {
                        songwritersDepth--;
                        if (songwritersDepth <= 0) {
                            inSongwriters = false;
                        }
                    } else if (inAgent && "agent".equals(local)) {
                        if (agentId != null && agentType != null) {
                            agentTypes.put(agentId, new AgentInfo(agentType, agentName));
                        } else if (agentName != null) {
                            // No id to key a line tag by, so surface the name as a credit.
                            standardCredits.add(agentName);
                        }
                        inAgent = false;
                        agentId = null;
                        agentType = null;
                        agentName = null;
                    } else if (inItunesMetadata && "itunesmetadata".equalsIgnoreCase(local)) {
                        inItunesMetadata = false;
                    }
                }
                event = p.next();
            }
        } catch (XmlPullParserException | IOException ex) {
            Logger.printDebug(() -> "Could not parse TTML head metadata", ex);
        }

        return new HeadMetadata(songwriters, amllCredits, morpheCredits, standardCredits,
                agentTypes, sidecarRoman, sidecarTrans, desc, morpheSource, morpheSourceUrl, offsetMs);
    }

    /** Reads a standard head element's text and adds it as a {@code "Label: value"} credit. */
    private static void addStandardCredit(List<String> credits, String label, XmlPullParser p)
            throws XmlPullParserException, IOException {
        String value = readTextContent(p).trim();
        if (!value.isEmpty()) {
            credits.add(label + ": " + value);
        }
    }

    @Nullable
    public static TtmlResult parse(String ttml) {
        if (ttml == null || ttml.isEmpty()) {
            return null;
        }
        try {
            HeadMetadata hm = parseHeadMetadata(ttml);

            // Title/Artist/Album/Copyright are standard metadata, not songwriters.
            List<String> songwriters = hm.songwriters().isEmpty()
                    ? null : hm.songwriters();
            // Credits: standard head fields first, then non-standard metadata. Head and meta
            // sources can name the same field with different case, so collapse them to one line.
            List<String> credits = LyricsMerge.dedupeCredits(combineCreditLists(
                    combineCreditLists(hm.standardCredits(), hm.amllCredits()),
                    hm.morpheCredits()));
            String about = hm.desc();
            Map<String, AgentInfo> agentTypes = hm.agentTypes();
            Map<String, List<RomajiSyllable>> sidecarRoman = hm.sidecarRoman();
            Map<String, SidecarTranslation> sidecarTrans = hm.sidecarTrans();

            XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
            factory.setNamespaceAware(true);
            XmlPullParser p = factory.newPullParser();
            p.setInput(new StringReader(ttml));

            List<LyricsLine> lines = new ArrayList<>();
            List<LyricsLine> romanization = new ArrayList<>();
            Map<String, List<LyricsLine>> translations = new HashMap<>();
            Map<String, List<LyricsLine>> romanizations = new HashMap<>();
            int mainLineCount;

            boolean noTiming = false;
            int frameRate = DEFAULT_FRAME_RATE;
            boolean inHead = false;
            boolean inBody = false;
            String divSongPart = null;
            Deque<String> divPartStack = new ArrayDeque<>();

            int event = p.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String local = localName(p.getName());

                    if ("tt".equals(local)) {
                        noTiming = "none".equalsIgnoreCase(
                                getLyricAttr(p, "timing", "itunes:timing"));
                        frameRate = parseFrameRate(getAttr(p, null, "frameRate", "frameRate"));
                    } else if ("head".equals(local)) {
                        inHead = true;
                    } else if ("body".equals(local)) {
                        inBody = true;
                    } else if ("div".equals(local) && inBody && !inHead) {
                        divPartStack.push(divSongPart != null ? divSongPart : "");
                        String part = readSongPart(p);
                        if (part != null) {
                            divSongPart = part;
                        }
                    } else if ("p".equals(local) && inBody && !inHead) {
                        String lineId = getLyricAttr(p, "key", "itunes:key");
                        String agentId = getAttr(p, NS_TTM, "agent", "ttm:agent");
                        String ownSongPart = readSongPart(p);
                        String lineSongPart = ownSongPart != null ? ownSongPart : divSongPart;
                        String pBeginRaw = noTiming ? null : getAttr(p, null, "begin", "begin");
                        String pEndRaw = noTiming ? null : getAttr(p, null, "end", "end");
                        String pDurRaw = noTiming ? null : getAttr(p, null, "dur", "dur");
                        final long pBegin = noTiming ? 0 : parseTime(pBeginRaw, frameRate);
                        final long pEnd = noTiming ? 0 : resolveEndTime(pBegin, pEndRaw, pDurRaw, frameRate);

                        ParsedLine pl = processPElement(p, pBegin, pEnd, frameRate);

                        final boolean hasText = pl != null && !pl.text().trim().isEmpty();
                        if (pl != null && (hasText || !pl.bgLines().isEmpty())) {
                            List<RomajiSyllable> lineSidecar =
                                    findSidecarRoman(lineId, sidecarRoman);
                            // Read off the sidecar before the words carry a reading, or the
                            // line loses the parts no word matched.
                            String romaText = buildLineRomaji(pl.words(), lineSidecar);
                            // Only assign per-word embedded romaji when every readable non-Latin word
                            // receives a reading; otherwise keep words clean so whole-line `romaText`
                            // is rendered without mixing scripts.
                            if (lineSidecar != null && !lineSidecar.isEmpty()) {
                                alignRomajiToWordsIfComplete(pl.words(), lineSidecar);
                            }

                            if (hasText) {
                                LyricsLine line = new LyricsLine(
                                        pl.begin(), pl.end(), pl.text(), pl.words(),
                                        agentId, false, false, lineSongPart);
                                lines.add(line);
                            }
                            mainLineCount = lines.size();

                            String bgAgent = pl.bgAgentId() != null ? pl.bgAgentId() : agentId;
                            for (LyricsLine bgSrc : pl.bgLines()) {
                                LyricsLine bgLine = new LyricsLine(
                                        bgSrc.startTimeMs(), bgSrc.endTimeMs(),
                                        bgSrc.text(), bgSrc.words(),
                                        bgAgent, false, true, lineSongPart);
                                lines.add(bgLine);
                            }

                            if (hasText) {
                                romanization.add(new LyricsLine(
                                        LyricsLine.NO_TIME, romaText));
                            }
                            for (int i = 0; i < pl.bgLines().size(); i++) {
                                romanization.add(new LyricsLine(LyricsLine.NO_TIME, ""));
                            }

                            buildRomanizations(lineId, sidecarRoman, pl.words(), romanizations,
                                    mainLineCount - 1, pl.bgLines().size());

                            buildTranslations(lineId, sidecarTrans, translations,
                                    mainLineCount - 1, pl.bgLines().size());

                            if (pl.inlineTranslations() != null) {
                                addInlineLines(translations, "", pl.inlineTranslations(), mainLineCount - 1);
                                padDerivedTo(translations, lines.size());
                            }

                            addInlineLines(romanizations, "", pl.inlineRomanizations(), mainLineCount - 1);
                            addInlineLines(translations, "bg:", pl.bgInlineTranslations(), mainLineCount);
                            addInlineLines(romanizations, "bg:", pl.bgInlineRomanizations(), mainLineCount);
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    switch (localName(p.getName())) {
                        case "head" -> inHead = false;
                        case "body" -> inBody = false;
                        case "div" -> {
                            String previous = divPartStack.isEmpty() ? "" : divPartStack.pop();
                            divSongPart = previous.isEmpty() ? null : previous;
                        }
                    }
                }
                event = p.next();
            }

            if (lines.isEmpty()) {
                return null;
            }

            resolveDuet(lines, agentTypes);

            padDerivedTo(translations, lines.size());
            padDerivedTo(romanizations, lines.size());

            Map<String, List<LyricsLine>> transOut =
                    translations.isEmpty() ? null : translations;
            Map<String, List<LyricsLine>> romaOut =
                    romanizations.isEmpty() ? null : romanizations;

            Map<String, String> agentNames;
            if (agentTypes.isEmpty()) {
                agentNames = null;
            } else {
                Map<String, String> names = new HashMap<>();
                for (Map.Entry<String, AgentInfo> e : agentTypes.entrySet()) {
                    if (e.getValue().name() != null) {
                        names.put(e.getKey(), e.getValue().name());
                    }
                }
                agentNames = names.isEmpty() ? null : names;
            }

            return new TtmlResult(lines,
                    LyricsMerge.hasText(romanization) ? romanization : null,
                    transOut, romaOut,
                    songwriters,
                    credits,
                    agentNames,
                    about,
                    hm.morpheSource(),
                    hm.morpheSourceUrl(),
                    hm.offsetMs());
        } catch (XmlPullParserException | IOException ex) {
            Logger.printDebug(() -> "Could not parse TTML to lyrics", ex);
            return null;
        }
    }

    private static void resolveDuet(List<LyricsLine> lines, Map<String, AgentInfo> agentTypes) {
        String lastPersonAgentId = null;
        boolean lastPersonIsDuet = false;

        for (int i = 0; i < lines.size(); i++) {
            LyricsLine original = lines.get(i);
            String agentId = original.agentId();
            if (agentId == null) {
                continue;
            }

            final int agentNum = extractAgentNumber(agentId);
            boolean isDuet;

            if (agentNum > 0) {
                isDuet = !LyricsLine.isCenteredAgentId(agentId) && (agentNum % 2 == 0);
            } else {
                AgentInfo info = agentTypes.get(agentId);
                String type = info != null ? info.type() : AGENT_TYPE_PERSON;

                if (AGENT_TYPE_GROUP.equals(type)) {
                    isDuet = false;
                } else if (lastPersonAgentId == null) {
                    isDuet = AGENT_TYPE_OTHER.equals(type);
                } else if (agentId.equals(lastPersonAgentId)) {
                    isDuet = lastPersonIsDuet;
                } else {
                    isDuet = !lastPersonIsDuet;
                }

                if (!AGENT_TYPE_GROUP.equals(type)) {
                    lastPersonAgentId = agentId;
                    lastPersonIsDuet = isDuet;
                }
            }

            lines.set(i, new LyricsLine(
                    original.startTimeMs(), original.endTimeMs(), original.text(),
                    original.words(), agentId, isDuet, original.isBG(),
                    original.songPart()));
        }
    }

    /** Extracts trailing integer from agent ID (e.g. "v1" -> 1, "singer2" -> 2). Returns 0 if none. */
    private static int extractAgentNumber(String agentId) {
        int end = agentId.length();
        while (end > 0 && Character.isDigit(agentId.charAt(end - 1))) {
            end--;
        }
        if (end == agentId.length()) return 0;
        try {
            return Integer.parseInt(agentId.substring(end));
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Could not extract agent number from ID: " + agentId, ex);
            return 0;
        }
    }

    private interface ElementReader {
        /**
         * Reads the rest of the element, including its end tag.
         */
        void read() throws XmlPullParserException, IOException;
    }

    private interface SidecarTextReader {
        /**
         * Reads the rest of the text element, including its end tag.
         *
         * @param lineKey Key of the line that the text is for.
         */
        void read(String lineKey) throws XmlPullParserException, IOException;
    }

    /**
     * Reads the rest of the current element, and passes all elements inside it that have the name to the reader.
     */
    private static void readElements(XmlPullParser p, String name, ElementReader reader)
            throws XmlPullParserException, IOException {
        int depth = 1;
        while (depth > 0) {
            final int event = p.next();
            if (event == XmlPullParser.END_DOCUMENT) {
                break;
            }
            if (event == XmlPullParser.START_TAG) {
                if (name.equals(localName(p.getName()))) {
                    reader.read();
                } else {
                    depth++;
                }
            } else if (event == XmlPullParser.END_TAG) {
                depth--;
            }
        }
    }

    /**
     * Reads the rest of a transliteration or a translation, which has a text element for each line.
     */
    private static void readSidecarTexts(XmlPullParser p, SidecarTextReader reader)
            throws XmlPullParserException, IOException {
        readElements(p, "text", () -> {
            String lineKey = getAttr(p, null, "for", "for");
            if (lineKey == null || lineKey.isEmpty()) {
                skipElement(p);
            } else {
                reader.read(lineKey);
            }
        });
    }

    private static void collectSidecarTransliterations(XmlPullParser p,
                                                       Map<String, List<RomajiSyllable>> map)
            throws XmlPullParserException, IOException {
        readElements(p, "transliteration", () -> {
            String lang = getAttr(p, NS_XML, "lang", "xml:lang");
            String keyPrefix = lang == null || lang.isEmpty() ? "" : lang + ":";
            readSidecarTexts(p, lineKey -> {
                List<RomajiSyllable> syllables = parseTransliterationText(p);
                if (!syllables.isEmpty()) {
                    map.put(keyPrefix + lineKey, syllables);
                }
            });
        });
    }

    private static List<RomajiSyllable> parseTransliterationText(XmlPullParser p)
            throws XmlPullParserException, IOException {
        List<RomajiSyllable> syllables = new ArrayList<>();
        int depth = 1;
        while (depth > 0) {
            final int event = p.next();
            if (event == XmlPullParser.END_DOCUMENT) {
                break;
            }
            if (event == XmlPullParser.START_TAG) {
                String local = localName(p.getName());
                if ("span".equals(local)) {
                    String begin = getAttr(p, null, "begin", "begin");
                    String end = getAttr(p, null, "end", "end");
                    String dur = getAttr(p, null, "dur", "dur");
                    if (hasTiming(begin, end, dur)) {
                        String raw = normalizeTextRaw(readTextContent(p));
                        if (!raw.trim().isEmpty()) {
                            final long beginMs = parseTime(begin);
                            final long endMs = resolveEndTime(beginMs, end, dur, DEFAULT_FRAME_RATE);
                            appendRomajiSyllable(syllables, beginMs, endMs, raw);
                        }
                    } else {
                        skipElement(p);
                    }
                } else {
                    depth++;
                }
            } else if (event == XmlPullParser.END_TAG) {
                depth--;
            } else if (event == XmlPullParser.TEXT) {
                String text = p.getText();
                if (text != null) {
                    String raw = normalizeTextRaw(text);
                    if (!raw.trim().isEmpty()) {
                        appendRomajiSyllable(syllables, 0, 0, raw);
                    } else if (!raw.isEmpty() && !syllables.isEmpty()) {
                        appendTrailingSpace(syllables);
                    }
                }
            }
        }
        return syllables;
    }

    private static void appendRomajiSyllable(List<RomajiSyllable> syllables,
                                             long beginMs, long endMs, String raw) {
        if (raw.isEmpty()) {
            return;
        }
        if (Character.isWhitespace(raw.charAt(0)) && !syllables.isEmpty()) {
            appendTrailingSpace(syllables);
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        String withTrail = Character.isWhitespace(raw.charAt(raw.length() - 1))
                ? trimmed + " " : trimmed;
        syllables.add(new RomajiSyllable(beginMs, endMs, withTrail));
    }

    private static void appendTrailingSpace(List<RomajiSyllable> syllables) {
        final int lastIdx = syllables.size() - 1;
        RomajiSyllable prev = syllables.get(lastIdx);
        if (!prev.text().isEmpty() && !Character.isWhitespace(prev.text().charAt(prev.text().length() - 1))) {
            syllables.set(lastIdx, new RomajiSyllable(prev.startMs(), prev.endMs(), prev.text() + " "));
        }
    }

    private static void collectSidecarTranslations(XmlPullParser p,
                                                   Map<String, SidecarTranslation> map)
            throws XmlPullParserException, IOException {
        readElements(p, "translation", () -> {
            String lang = getAttr(p, NS_XML, "lang", "xml:lang");
            if (lang == null || lang.isEmpty()) {
                skipElement(p);
                return;
            }
            readSidecarTexts(p, lineKey -> {
                SidecarTranslation translation = parseTranslationText(p);
                if (!translation.text().isEmpty()) {
                    map.put(lang + ":" + lineKey, translation);
                }
            });
        });
    }

    private static SidecarTranslation parseTranslationText(XmlPullParser p)
            throws XmlPullParserException, IOException {
        StringBuilder mainFullText = new StringBuilder();
        List<Word> mainWords = new ArrayList<>();
        StringBuilder bgFullText = new StringBuilder();
        List<Word> bgWords = new ArrayList<>();
        boolean inBg = false;
        int bgWrapperDepth = 0;

        boolean inMainWord = false;
        StringBuilder mainWordBuf = new StringBuilder();
        long mainWordBegin = 0, mainWordEnd = 0;

        boolean inBgWord = false;
        StringBuilder bgWordBuf = new StringBuilder();
        long bgWordBegin = 0, bgWordEnd = 0;

        int depth = 1;

        while (depth > 0) {
            final int event = p.next();
            if (event == XmlPullParser.END_DOCUMENT) {
                break;
            }
            if (event == XmlPullParser.START_TAG) {
                depth++;
                String local = localName(p.getName());
                String role = getAttr(p, NS_TTM, "role", "ttm:role");

                if ("x-bg".equals(role)) {
                    inBg = true;
                } else if ("br".equals(local)) {
                    // A line break inside the translation: treat as a word separator.
                    if (inBgWord) {
                        bgWordBuf.append(' ');
                    } else if (inMainWord) {
                        mainWordBuf.append(' ');
                    } else if (inBg) {
                        endWordWithBreak(bgWords, bgFullText);
                    } else {
                        endWordWithBreak(mainWords, mainFullText);
                    }
                } else if ("span".equals(local)) {
                    String beginAttr = getAttr(p, null, "begin", "begin");
                    String endAttr = getAttr(p, null, "end", "end");
                    String durAttr = getAttr(p, null, "dur", "dur");
                    if (inBgWord || inMainWord) {
                        // Nested in a timed word: its text belongs to the word.
                    } else if (hasTiming(beginAttr, endAttr, durAttr)) {
                        if (inBg) {
                            inBgWord = true;
                            bgWordBuf.setLength(0);
                            bgWordBegin = parseTime(beginAttr);
                            bgWordEnd = resolveEndTime(bgWordBegin, endAttr, durAttr, DEFAULT_FRAME_RATE);
                        } else {
                            inMainWord = true;
                            mainWordBuf.setLength(0);
                            mainWordBegin = parseTime(beginAttr);
                            mainWordEnd = resolveEndTime(mainWordBegin, endAttr, durAttr, DEFAULT_FRAME_RATE);
                        }
                    } else if (inBg) {
                        bgWrapperDepth++;
                    } else {
                        depth++; // plain wrapper span
                    }
                } else {
                    depth++;
                }
            } else if (event == XmlPullParser.END_TAG) {
                depth--;
                if (depth <= 1) {
                    if (inBgWord) {
                        inBgWord = false;
                        addWord(bgWords, bgFullText, bgWordBuf.toString(), bgWordBegin, bgWordEnd, false);
                    } else if (inMainWord) {
                        inMainWord = false;
                        addWord(mainWords, mainFullText, mainWordBuf.toString(), mainWordBegin, mainWordEnd, false);
                    } else if (inBg && bgWrapperDepth > 0) {
                        bgWrapperDepth--;
                    } else if (inBg) {
                        inBg = false;
                    }
                }
            } else if (event == XmlPullParser.TEXT) {
                String raw = p.getText();
                if (raw == null || raw.isEmpty()) continue;
                if (inBgWord) {
                    bgWordBuf.append(raw);
                } else if (inMainWord) {
                    mainWordBuf.append(raw);
                } else if (inBg && bgWrapperDepth == 0) {
                    bgFullText.append(raw);
                    // Whitespace between bg word spans
                    if (!raw.contains("\n") && raw.trim().isEmpty()) {
                        endLastWordWithSpace(bgWords);
                    }
                } else if (!inBg) {
                    mainFullText.append(raw);
                    // Whitespace between main word spans
                    if (!raw.contains("\n") && raw.trim().isEmpty()) {
                        endLastWordWithSpace(mainWords);
                    }
                }
            }
        }

        String main = normalizeText(mainFullText.toString());
        String bg = normalizeText(bgFullText.toString());

        trimWords(mainWords);
        trimWords(bgWords);

        return new SidecarTranslation(main, timedWordsOrNull(mainWords),
                bg.isEmpty() ? null : bg, timedWordsOrNull(bgWords));
    }

    /**
     * @return The words, or null if there are none or the only one has no time.
     */
    @Nullable
    private static List<Word> timedWordsOrNull(List<Word> words) {
        final boolean untimed = words.isEmpty()
                || (words.size() == 1 && words.get(0).startMs() == 0 && words.get(0).endMs() == 0);
        return untimed ? null : words;
    }

    /**
     * Adds the text of a span as a word. A space before the text belongs to the word before it.
     *
     * @param ignoreSpaces If spaces around the text are not spaces between words.
     */
    private static void addWord(List<Word> words, StringBuilder fullText, String rawText,
                                long startMs, long endMs, boolean ignoreSpaces) {
        String normalized = normalizeTextRaw(rawText);
        fullText.append(normalized);
        if (normalized.isEmpty()) {
            return;
        }

        final boolean startsWithSpace = !ignoreSpaces && Character.isWhitespace(normalized.charAt(0));
        final boolean endsWithSpace = !ignoreSpaces
                && Character.isWhitespace(normalized.charAt(normalized.length() - 1));
        if (startsWithSpace) {
            endLastWordWithSpace(words);
        }
        String text = normalized.trim();
        if (!text.isEmpty()) {
            words.add(new Word(startMs, endMs, text, null, endsWithSpace));
        }
    }

    /** Splits one timed word's span over the pieces a nested ruby made of it, by text length. */
    private static void retimeBorrowedWordSpan(List<Word> words, int from, long beginMs, long endMs) {
        if (from < 0 || words.size() - from <= 1 || endMs <= beginMs) {
            return;
        }
        long total = 0;
        for (int i = from; i < words.size(); i++) {
            Word w = words.get(i);
            if (w.startMs() != beginMs || w.endMs() != endMs) {
                return; // A piece with timings of its own: leave the span alone.
            }
            total += Math.max(1, w.text().length());
        }
        long span = endMs - beginMs;
        long used = 0;
        long segBegin = beginMs;
        for (int i = from; i < words.size(); i++) {
            Word w = words.get(i);
            used += Math.max(1, w.text().length());
            long segEnd = i == words.size() - 1 ? endMs : beginMs + span * used / total;
            if (segEnd <= segBegin) {
                segEnd = segBegin + 1;
            }
            words.set(i, new Word(Math.min(segBegin, endMs), Math.min(segEnd, endMs),
                    w.text(), w.romaji(), w.endsWithSpace(), w.ruby()));
            segBegin = segEnd;
        }
    }

    /**
     * Adds the text of a translation or romanization span after the text the language already has.
     */
    private static void addInlineText(Map<String, String> texts, @Nullable String lang, StringBuilder spanText) {
        String text = spanText.toString().trim();
        if (lang != null && !text.isEmpty()) {
            texts.merge(lang, text, (first, second) -> first + " " + second);
        }
    }

    private static void endLastWordWithSpace(List<Word> words) {
        if (words.isEmpty()) {
            return;
        }
        final int lastIndex = words.size() - 1;
        Word last = words.get(lastIndex);
        if (!last.endsWithSpace()) {
            words.set(lastIndex, last.withEndsWithSpace(true));
        }
    }

    /**
     * Removes the space before the first and after the last word.
     */
    private static void trimWords(List<Word> words) {
        if (words.isEmpty()) {
            return;
        }
        Word first = words.get(0);
        if (first.text().startsWith(" ")) {
            words.set(0, first.withText(first.text().trim()));
        }
        final int lastIndex = words.size() - 1;
        Word last = words.get(lastIndex);
        if (last.text().endsWith(" ") || last.endsWithSpace()) {
            words.set(lastIndex, last.withText(last.text().trim()).withEndsWithSpace(false));
        }
    }

    /** A line break between words: the word before it now ends in a space, as does the text. */
    private static void endWordWithBreak(List<Word> words, StringBuilder text) {
        endLastWordWithSpace(words);
        if (Utils.isNotEmpty(text) && text.charAt(text.length() - 1) != ' ') {
            text.append(' ');
        }
    }

    @SuppressWarnings({"DataFlowIssue", "StatementWithEmptyBody"})
    private static ParsedLine processPElement(XmlPullParser p, long pBegin, long pEnd, int frameRate)
            throws XmlPullParserException, IOException {

        List<Word> words = new ArrayList<>();
        StringBuilder fullText = new StringBuilder();

        boolean inTranslation = false;
        StringBuilder transBuf = new StringBuilder();
        String transLang = null;
        boolean inRoman = false;
        StringBuilder romanBuf = new StringBuilder();
        String romanLang = null;

        Map<String, String> inlineTrans = new HashMap<>();
        Map<String, String> inlineRoma = new HashMap<>();
        Map<String, String> bgInlineTrans = new HashMap<>();
        Map<String, String> bgInlineRoma = new HashMap<>();

        boolean inBg = false;
        List<Word> bgWords = new ArrayList<>();
        StringBuilder bgFullText = new StringBuilder();
        StringBuilder bgWordBuf = new StringBuilder();
        long bgWordBegin = 0, bgWordEnd = 0;
        int bgWordInnerDepth = 0;
        int bgWordSegmentStart = 0;
        int bgWrapperDepth = 0;
        String bgAgentId = null;
        long bgBeginMs = 0, bgEndMs = 0;
        StringBuilder bgTransBuf = new StringBuilder();
        StringBuilder bgRomanBuf = new StringBuilder();
        boolean inBgTranslation = false;
        boolean inBgRoman = false;
        boolean inBgWord = false;
        List<LyricsLine> bgLines = new ArrayList<>();

        boolean inWord = false;
        StringBuilder wordBuf = new StringBuilder();
        long wordBegin = 0, wordEnd = 0;
        int wordInnerDepth = 0;
        int wordSegmentStart = 0;
        int wrapperDepth = 0;

        boolean inRubyContainer = false;
        int rubyContainerInnerDepth = 0;
        boolean inRubyBase = false;
        int rubyBaseInnerDepth = 0;
        StringBuilder rubyBaseBuf = new StringBuilder();
        boolean inRubyTextContainer = false;
        int rubyTextContainerInnerDepth = 0;
        boolean inRubyText = false;
        int rubyTextInnerDepth = 0;
        StringBuilder rubyTextBuf = new StringBuilder();
        long rubyTextBegin = 0, rubyTextEnd = 0;
        long rubyContainerBegin = 0, rubyContainerEnd = 0;
        List<RomajiSyllable> rubyTags = new ArrayList<>();

        int depth = 1;

        while (depth > 0) {
            final int event = p.next();
            if (event == XmlPullParser.END_DOCUMENT) {
                break;
            }
            if (event == XmlPullParser.START_TAG) {
                depth++;
                String local = localName(p.getName());
                String htmlRuby = htmlRubyRole(local);

                if ("br".equals(local)) {
                    // A line break inside a paragraph: treat as a word separator.
                    if (inBgTranslation) {
                        bgTransBuf.append(' ');
                    } else if (inBgRoman) {
                        bgRomanBuf.append(' ');
                    } else if (inRubyContainer) {
                        if (inRubyBase) {
                            rubyBaseBuf.append(' ');
                        } else if (inRubyText) {
                            rubyTextBuf.append(' ');
                        }
                    } else if (inBgWord) {
                        bgWordBuf.append(' ');
                    } else if (inBg && bgWrapperDepth == 0) {
                        endWordWithBreak(bgWords, bgFullText);
                    } else if (inTranslation) {
                        transBuf.append(' ');
                    } else if (inRoman) {
                        romanBuf.append(' ');
                    } else if (inWord) {
                        wordBuf.append(' ');
                    } else if (!inBg) {
                        endWordWithBreak(words, fullText);
                    }
                    continue;
                }

                if (!"span".equals(local) && htmlRuby == null) {
                    continue;
                }

                String role = getAttr(p, NS_TTM, "role", "ttm:role");
                String rubyAttr = getAttr(p, NS_TTS, "ruby", "tts:ruby");
                String ruby = rubyAttr != null ? rubyAttr : htmlRuby;
                String beginAttr = getAttr(p, null, "begin", "begin");
                String endAttr = getAttr(p, null, "end", "end");
                String durAttr = getAttr(p, null, "dur", "dur");

                // Ruby is settled first: an annotation sits inside the vocal it reads,
                // so the background branch below would drop its base text.
                if ("container".equals(ruby)) {
                    inRubyContainer = true;
                    rubyContainerInnerDepth = 0;
                    rubyBaseInnerDepth = 0;
                    rubyTextContainerInnerDepth = 0;
                    rubyTextInnerDepth = 0;
                    rubyBaseBuf.setLength(0);
                    rubyTags.clear();
                    rubyContainerBegin = parseTime(beginAttr, frameRate);
                    rubyContainerEnd = resolveEndTime(rubyContainerBegin, endAttr, durAttr, frameRate);
                    if (rubyContainerBegin == 0 && rubyContainerEnd == 0) {
                        if (inBg && inBgWord) {
                            rubyContainerBegin = bgWordBegin;
                            rubyContainerEnd = bgWordEnd;
                        } else if (!inBg && inWord) {
                            rubyContainerBegin = wordBegin;
                            rubyContainerEnd = wordEnd;
                        }
                    }
                    // The word stays open around the ruby. What it holds so far comes before the ruby.
                    if (inBg && inBgWord && Utils.isNotEmpty(bgWordBuf)) {
                        String rawBgWord = bgWordBuf.toString();
                        addWord(bgWords, bgFullText, rawBgWord, bgWordBegin, bgWordEnd, rawBgWord.contains("\n"));
                        bgWordBuf.setLength(0);
                    } else if (!inBg && inWord && Utils.isNotEmpty(wordBuf)) {
                        String rawWord = wordBuf.toString();
                        addWord(words, fullText, rawWord, wordBegin, wordEnd, rawWord.contains("\n"));
                        wordBuf.setLength(0);
                    }
                } else if ("base".equals(ruby) && inRubyContainer) {
                    inRubyBase = true;
                    rubyBaseInnerDepth = 0;
                    rubyBaseBuf.setLength(0);
                    final long b = parseTime(beginAttr, frameRate);
                    final long e = resolveEndTime(b, endAttr, durAttr, frameRate);
                    if (b > 0) rubyContainerBegin = b;
                    if (e > 0) rubyContainerEnd = e;
                } else if ("textContainer".equals(ruby) && inRubyContainer) {
                    inRubyTextContainer = true;
                    rubyTextContainerInnerDepth = 0;
                } else if ("text".equals(ruby) && (inRubyTextContainer || inRubyContainer)) {
                    inRubyText = true;
                    rubyTextInnerDepth = 0;
                    rubyTextBuf.setLength(0);
                    rubyTextBegin = parseTime(beginAttr, frameRate);
                    rubyTextEnd = resolveEndTime(rubyTextBegin, endAttr, durAttr, frameRate);
                } else if (inRubyContainer) {
                    // A span nested in the ruby, such as one timing each mora of the base.
                    final long b = parseTime(beginAttr, frameRate);
                    final long e = resolveEndTime(b, endAttr, durAttr, frameRate);
                    if (inRubyText) {
                        rubyTextInnerDepth++;
                        if (b > 0 && (rubyTextBegin == 0 || b < rubyTextBegin)) rubyTextBegin = b;
                        if (e > rubyTextEnd) rubyTextEnd = e;
                    } else if (inRubyBase) {
                        rubyBaseInnerDepth++;
                        if (b > 0 && (rubyContainerBegin == 0 || b < rubyContainerBegin))
                            rubyContainerBegin = b;
                        if (e > rubyContainerEnd) rubyContainerEnd = e;
                    } else if (inRubyTextContainer) {
                        rubyTextContainerInnerDepth++;
                    } else {
                        rubyContainerInnerDepth++;
                        if (b > 0 && (rubyContainerBegin == 0 || b < rubyContainerBegin))
                            rubyContainerBegin = b;
                        if (e > rubyContainerEnd) rubyContainerEnd = e;
                    }
                } else if (inBg) {
                    if ("x-translation".equals(role)) {
                        inBgTranslation = true;
                        bgTransBuf.setLength(0);
                    } else if ("x-roman".equals(role)) {
                        inBgRoman = true;
                        bgRomanBuf.setLength(0);
                    } else if (inBgWord) {
                        bgWordInnerDepth++; // Nested in the timed word: part of it.
                    } else if (hasTiming(beginAttr, endAttr, durAttr)) {
                        inBgWord = true;
                        bgWordInnerDepth = 0;
                        bgWordSegmentStart = bgWords.size();
                        bgWordBuf.setLength(0);
                        bgWordBegin = parseTime(beginAttr, frameRate);
                        bgWordEnd = resolveEndTime(bgWordBegin, endAttr, durAttr, frameRate);
                    } else {
                        bgWrapperDepth++;
                    }
                } else if ("x-bg".equals(role)) {
                    inBg = true;
                    bgWords.clear();
                    bgFullText.setLength(0);
                    bgWrapperDepth = 0;
                    bgAgentId = getAttr(p, NS_TTM, "agent", "ttm:agent");
                    bgBeginMs = parseTime(beginAttr, frameRate);
                    bgEndMs = resolveEndTime(bgBeginMs, endAttr, durAttr, frameRate);
                } else if ("x-translation".equals(role)) {
                    inTranslation = true;
                    transBuf.setLength(0);
                    transLang = getAttr(p, NS_XML, "lang", "xml:lang");
                } else if ("x-roman".equals(role)) {
                    inRoman = true;
                    romanBuf.setLength(0);
                    romanLang = getAttr(p, NS_XML, "lang", "xml:lang");
                } else if (inWord) {
                    wordInnerDepth++; // Nested in the timed word: part of it.
                } else if (hasTiming(beginAttr, endAttr, durAttr)) {
                    inWord = true;
                    wordInnerDepth = 0;
                    wordSegmentStart = words.size();
                    wordBuf.setLength(0);
                    wordBegin = parseTime(beginAttr, frameRate);
                    wordEnd = resolveEndTime(wordBegin, endAttr, durAttr, frameRate);
                } else {
                    wrapperDepth++;
                }
            } else if (event == XmlPullParser.END_TAG) {
                String local = localName(p.getName());

                if ("span".equals(local) || htmlRubyRole(local) != null) {
                    if (inBgTranslation) {
                        inBgTranslation = false;
                        addInlineText(bgInlineTrans, "bg", bgTransBuf);
                    } else if (inBgRoman) {
                        inBgRoman = false;
                        addInlineText(bgInlineRoma, "bg", bgRomanBuf);
                    } else if (inRubyText && inRubyContainer) {
                        if (rubyTextInnerDepth > 0) {
                            rubyTextInnerDepth--;
                        } else {
                            inRubyText = false;
                            String text = normalizeText(rubyTextBuf.toString());
                            if (!text.isEmpty()) {
                                rubyTags.add(new RomajiSyllable(
                                        rubyTextBegin, rubyTextEnd, text));
                            }
                        }
                    } else if (inRubyBase && inRubyContainer) {
                        if (rubyBaseInnerDepth > 0) {
                            rubyBaseInnerDepth--;
                        } else {
                            inRubyBase = false;
                        }
                    } else if (inRubyTextContainer && inRubyContainer) {
                        if (rubyTextContainerInnerDepth > 0) {
                            rubyTextContainerInnerDepth--;
                        } else {
                            inRubyTextContainer = false;
                        }
                    } else if (inRubyContainer) {
                        if (rubyContainerInnerDepth > 0) {
                            rubyContainerInnerDepth--;
                        } else {
                            inRubyContainer = false;
                            String baseText = normalizeText(rubyBaseBuf.toString());
                            if (!baseText.isEmpty()) {
                                long rBegin = 0, rEnd = 0;
                                if (!rubyTags.isEmpty()) {
                                    rBegin = rubyTags.get(0).startMs();
                                    rEnd = rubyTags.get(rubyTags.size() - 1).endMs();
                                }
                                if (rBegin == 0 && rEnd == 0) {
                                    rBegin = rubyContainerBegin;
                                    rEnd = rubyContainerEnd;
                                }
                                StringBuilder rubyBuilder = new StringBuilder();
                                for (RomajiSyllable rs : rubyTags) {
                                    if (Utils.isNotEmpty(rubyBuilder)) rubyBuilder.append(' ');
                                    rubyBuilder.append(rs.text());
                                }
                                String rubyText = Utils.isNotEmpty(rubyBuilder) ? rubyBuilder.toString() : null;
                                // The ruby is drawn as furigana. The romaji reads the kana, which is
                                // the ruby unless that is a gloss, such as "Normal" over ノルマ.
                                String romaji;
                                if (ScriptDetector.containsKana(rubyText)) {
                                    romaji = KanaRomanizer.romanizeSyllables(rubyText);
                                } else if (ScriptDetector.containsKana(baseText)) {
                                    romaji = KanaRomanizer.romanizeSyllables(baseText);
                                } else {
                                    romaji = null;
                                }

                                // The base is the sung text either way, only the line differs.
                                Word word = new Word(rBegin, rEnd, baseText, romaji, false, rubyText);
                                if (inBg) {
                                    bgFullText.append(baseText);
                                    bgWords.add(word);
                                } else {
                                    fullText.append(baseText);
                                    words.add(word);
                                }
                            }
                        }
                    } else if (inBgWord && bgWordInnerDepth > 0) {
                        bgWordInnerDepth--;
                    } else if (inBgWord) {
                        inBgWord = false;
                        // A line break in the word is only layout of the file.
                        String rawBgWord = bgWordBuf.toString();
                        addWord(bgWords, bgFullText, rawBgWord, bgWordBegin, bgWordEnd, rawBgWord.contains("\n"));
                        retimeBorrowedWordSpan(bgWords, bgWordSegmentStart, bgWordBegin, bgWordEnd);
                    } else if (inBg && bgWrapperDepth > 0) {
                        bgWrapperDepth--;
                    } else if (inBg) {
                        flushBgLine(bgLines, bgWords, bgFullText, bgBeginMs, bgEndMs,
                                pBegin, pEnd);
                        bgWords.clear();
                        bgFullText.setLength(0);
                        inBg = false;
                    } else if (inTranslation) {
                        inTranslation = false;
                        addInlineText(inlineTrans, transLang, transBuf);
                    } else if (inRoman) {
                        inRoman = false;
                        addInlineText(inlineRoma, romanLang, romanBuf);
                    } else if (inWord && wordInnerDepth > 0) {
                        wordInnerDepth--;
                    } else if (inWord) {
                        inWord = false;
                        // A line break in the word is only layout of the file.
                        String rawWord = wordBuf.toString();
                        addWord(words, fullText, rawWord, wordBegin, wordEnd, rawWord.contains("\n"));
                        retimeBorrowedWordSpan(words, wordSegmentStart, wordBegin, wordEnd);
                    } else if (wrapperDepth > 0) {
                        wrapperDepth--;
                    }
                }
                depth--;
            } else if (event == XmlPullParser.TEXT) {
                String raw = p.getText();
                if (raw == null || raw.isEmpty()) continue;
                final boolean isWhitespace = raw.trim().isEmpty();
                final boolean hasNewline = raw.contains("\n");

                if (inBgTranslation) {
                    bgTransBuf.append(raw);
                } else if (inBgRoman) {
                    bgRomanBuf.append(raw);
                } else if (inRubyBase && inRubyContainer) {
                    rubyBaseBuf.append(raw);
                } else if (inRubyText && inRubyContainer) {
                    rubyTextBuf.append(raw);
                } else if (inRubyContainer) {
                    // Text between the base and the ruby text is only layout whitespace.
                } else if (inBgWord) {
                    bgWordBuf.append(raw);
                } else if (inBg && bgWrapperDepth == 0) {
                    if (!isWhitespace) {
                        bgFullText.append(raw);
                    } else if (!bgWords.isEmpty()
                            && (!hasNewline || !isContinuousCjk(bgWords.get(bgWords.size() - 1).text()))) {
                        endWordWithBreak(bgWords, bgFullText);
                    }
                } else if (inTranslation) {
                    transBuf.append(raw);
                } else if (inRoman) {
                    romanBuf.append(raw);
                } else if (inWord && !inRubyContainer) {
                    wordBuf.append(raw);
                } else if (!inBg && !inRubyContainer) {
                    if (!isWhitespace) {
                        fullText.append(raw);
                    } else if (!words.isEmpty()
                            && (!hasNewline || !isContinuousCjk(words.get(words.size() - 1).text()))) {
                        endWordWithBreak(words, fullText);
                    }
                }
            }
        }

        String lineText = normalizeText(fullText.toString());

        // A background vocal that is still open ends with its line.
        if (inBg) {
            flushBgLine(bgLines, bgWords, bgFullText, bgBeginMs, bgEndMs, pBegin, pEnd);
            inBg = false;
        }

        if (lineText.trim().isEmpty() && bgLines.isEmpty()) {
            return null;
        }

        // The words give the line its range, so a syllable sung past the line's own end is not cut off.
        long effectiveBegin = pBegin;
        long effectiveEnd = pEnd;
        if (!words.isEmpty()) {
            long minStart = Long.MAX_VALUE;
            long maxEnd = 0;
            for (Word w : words) {
                if (w.startMs() > 0 && w.startMs() < minStart) minStart = w.startMs();
                if (w.endMs() > 0 && w.endMs() > maxEnd) maxEnd = w.endMs();
            }
            if (minStart < Long.MAX_VALUE && maxEnd > 0) {
                if (effectiveBegin == 0 || minStart < effectiveBegin) {
                    effectiveBegin = minStart;
                }
                if (effectiveEnd == 0 || maxEnd > effectiveEnd) {
                    effectiveEnd = maxEnd;
                }
            }
        } else if ((effectiveBegin == 0 || effectiveEnd == 0) && !bgLines.isEmpty()) {
            effectiveBegin = bgLines.get(0).startTimeMs();
            effectiveEnd = bgLines.get(bgLines.size() - 1).endTimeMs();
        }

        if (effectiveBegin == 0 && effectiveEnd == 0 && words.isEmpty() && bgLines.isEmpty()) {
            effectiveBegin = LyricsLine.NO_TIME;
            effectiveEnd = LyricsLine.NO_TIME;
        }

        trimWords(words);

        if (inBg) {
            // Defensive: only reachable if an x-bg span was never closed.
            flushBgLine(bgLines, bgWords, bgFullText, bgBeginMs, bgEndMs, pBegin, pEnd);
        }
        for (LyricsLine bg : bgLines) {
            if (bg.endTimeMs() > effectiveEnd && effectiveEnd > 0) {
                effectiveEnd = bg.endTimeMs();
            }
        }

        return new ParsedLine(effectiveBegin, effectiveEnd, lineText, words, bgLines,
                bgAgentId,
                inlineTrans.isEmpty() ? null : inlineTrans,
                inlineRoma.isEmpty() ? null : inlineRoma,
                bgInlineTrans.isEmpty() ? null : bgInlineTrans,
                bgInlineRoma.isEmpty() ? null : bgInlineRoma);
    }

    private static void flushBgLine(
            List<LyricsLine> bgLines,
            List<Word> bgWords,
            StringBuilder bgFullText,
            long bgBeginMs,
            long bgEndMs,
            long pBegin,
            long pEnd) {
        if (bgWords.isEmpty() && Utils.isEmpty(bgFullText)) {
            return;
        }
        String bgText = normalizeText(bgFullText.toString());
        if (!bgText.trim().isEmpty()) {
            String cleanBgText = bgText.trim();
            if (!Settings.preserveBackgroundBrackets()) {
                cleanBgText = bgText.replaceAll("^[(（]+", "").replaceAll("[)）]+$", "").trim();
                stripBgWordParens(bgWords);
            }
            if (!cleanBgText.isEmpty()) {
                final long bgStart = bgBeginMs > 0 ? bgBeginMs : (bgWords.isEmpty() ? pBegin : bgWords.get(0).startMs());
                final long bgEnd = bgEndMs > 0 ? bgEndMs : (bgWords.isEmpty() ? pEnd : bgWords.get(bgWords.size() - 1).endMs());
                bgLines.add(new LyricsLine(bgStart, bgEnd, cleanBgText, new ArrayList<>(bgWords)));
            }
        }
        bgWords.clear();
        bgFullText.setLength(0);
    }

    private static void stripBgWordParens(List<Word> bgWords) {
        if (bgWords.isEmpty()) return;
        Word first = bgWords.get(0);
        String strippedFirst = TextTrim.stripLeading(
                first.text().replaceAll("^[(（]+", ""));
        if (!strippedFirst.equals(first.text())) {
            bgWords.set(0, first.withText(strippedFirst));
        }
        final int lastIdx = bgWords.size() - 1;
        Word last = bgWords.get(lastIdx);
        String strippedLast = TextTrim.stripTrailing(
                last.text().replaceAll("[)）]+$", ""));
        if (!strippedLast.equals(last.text())) {
            bgWords.set(lastIdx, last.withText(strippedLast).withEndsWithSpace(false));
        }
    }

    public static boolean isContinuousCjk(@Nullable String s) {
        if (s == null || s.isEmpty()) return false;
        int cp = s.codePointBefore(s.length());
        Character.UnicodeBlock b = Character.UnicodeBlock.of(cp);
        return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
                || b == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || b == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || b == Character.UnicodeBlock.HIRAGANA
                || b == Character.UnicodeBlock.KATAKANA;
    }

    /**
     * Aligns sidecar transliteration syllables to {@code words} into a scratch list and commits
     * back only if every readable non-Latin word receives a reading, preventing partial Kanji leaks.
     */
    private static void alignRomajiToWordsIfComplete(List<Word> words,
                                                     List<RomajiSyllable> sidecar) {
        if (words.isEmpty() || sidecar.isEmpty()) {
            return;
        }
        List<Word> candidate = new ArrayList<>(words);
        alignRomajiToWords(candidate, sidecar);
        for (Word w : candidate) {
            String text = w.text() != null ? w.text().trim() : "";
            if (text.isEmpty() || !hasReadableLetterOrDigit(text)
                    || LyricsRomanizer.isPurelyLatinScript(text)) {
                continue;
            }
            if (w.romaji() == null || w.romaji().trim().isEmpty()) {
                return;
            }
        }
        for (int i = 0; i < words.size(); i++) {
            words.set(i, candidate.get(i));
        }
    }

    private static boolean hasReadableLetterOrDigit(String text) {
        for (int i = 0; i < text.length(); ) {
            final int cp = Character.codePointAt(text, i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSidecarTiming(List<RomajiSyllable> sidecar) {
        for (RomajiSyllable sub : sidecar) {
            if (sub.endMs() > sub.startMs()) {
                return true;
            }
        }
        return false;
    }

    private static void alignRomajiToWords(List<Word> words,
                                           List<RomajiSyllable> sidecar) {
        if (words.isEmpty() || sidecar.isEmpty()) {
            return;
        }
        // Pair syllables directly by index only when the sidecar has no per-syllable timing
        // and matches the word count 1:1; timed sidecars must satisfy interval matching.
        if (sidecar.size() == words.size() && !hasSidecarTiming(sidecar)) {
            for (int i = 0; i < words.size(); i++) {
                Word main = words.get(i);
                String piece = sidecar.get(i).text().trim();
                if (!piece.isEmpty()) {
                    words.set(i, main.withRomaji(piece));
                }
            }
            return;
        }

        int romanSearchStart = 0;

        for (int i = 0; i < words.size(); i++) {
            Word main = words.get(i);
            final long nextWordStart = (i + 1 < words.size()) ? words.get(i + 1).startMs() : Long.MAX_VALUE;
            final long mainEndBound = Math.min(main.endMs(), nextWordStart);

            // Collect all consecutive sidecar syllables whose span falls inside this word's window
            // (e.g. "no", "ru", "ma" inside "ノルマ" [750ms..1550ms]).
            StringBuilder multiRoma = new StringBuilder();
            int multiLastIdx = -1;
            double maxIou = 0;
            int bestIdx = -1;

            int j = romanSearchStart;
            while (j < sidecar.size()) {
                RomajiSyllable sub = sidecar.get(j);
                if (sub.startMs() >= mainEndBound + FAST_TRACK_MS && sub.startMs() > main.startMs() + FAST_TRACK_MS) {
                    break;
                }

                final long overlapStart = Math.max(main.startMs(), sub.startMs());
                final long overlapEnd = Math.min(main.endMs(), sub.endMs());
                final long intersection = Math.max(0, overlapEnd - overlapStart);
                final long subDur = Math.max(1, sub.endMs() - sub.startMs());

                final boolean startsTogether = Math.abs(main.startMs() - sub.startMs()) <= FAST_TRACK_MS;
                final boolean mostlyInsideMain = intersection * 2 >= subDur
                        && sub.startMs() >= main.startMs() - FAST_TRACK_MS
                        && sub.endMs() <= main.endMs() + FAST_TRACK_MS * 2;

                if (startsTogether || mostlyInsideMain) {
                    String piece = sub.text() != null ? sub.text().trim() : "";
                    if (!piece.isEmpty()) {
                        if (Utils.isNotEmpty(multiRoma)) multiRoma.append(' ');
                        multiRoma.append(piece);
                        multiLastIdx = j;
                    }
                }

                if (intersection > 0) {
                    final long unionStart = Math.min(main.startMs(), sub.startMs());
                    final long unionEnd = Math.max(main.endMs(), sub.endMs());
                    final double iou = (double) intersection / Math.max(1, unionEnd - unionStart);
                    if (iou > maxIou) {
                        maxIou = iou;
                        bestIdx = j;
                    }
                }
                j++;
            }

            if (multiLastIdx >= 0 && Utils.isNotEmpty(multiRoma)) {
                words.set(i, main.withRomaji(multiRoma.toString()));
                romanSearchStart = multiLastIdx + 1;
            } else if (bestIdx >= 0 && maxIou >= MIN_IOU) {
                RomajiSyllable sub = sidecar.get(bestIdx);
                words.set(i, main.withRomaji(sub.text().trim()));
                romanSearchStart = bestIdx + 1;
            }
        }
    }

    @Nullable
    private static List<RomajiSyllable> findSidecarRoman(String lineId,
                                                         Map<String, List<RomajiSyllable>> sidecarRoman) {
        List<RomajiSyllable> exact = sidecarRoman.get(lineId);
        if (exact != null) return exact;
        for (Map.Entry<String, List<RomajiSyllable>> e : sidecarRoman.entrySet()) {
            String key = e.getKey();
            final int sep = key.indexOf(':');
            if (sep > 0 && key.substring(sep + 1).equals(lineId)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String buildLineRomaji(List<Word> words,
                                          @Nullable List<RomajiSyllable> sidecar) {
        if (sidecar != null && !sidecar.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (RomajiSyllable s : sidecar) {
                if (s.text().isEmpty()) continue;
                sb.append(s.text());
            }
            String result = sb.toString().trim();
            if (!result.isEmpty() && LyricsRomanizer.isPurelyLatinScript(result)) {
                return result;
            }
        }

        StringBuilder perWord = new StringBuilder();
        boolean hasPerWord = false;
        for (Word w : words) {
            if (w.romaji() != null && !w.romaji().isEmpty() && LyricsRomanizer.isPurelyLatinScript(w.romaji())) {
                hasPerWord = true;
                break;
            }
        }
        if (hasPerWord) {
            for (Word w : words) {
                String r = w.romaji();
                if (r != null && !r.isEmpty() && LyricsRomanizer.isPurelyLatinScript(r)) {
                    perWord.append(r);
                    if (w.endsWithSpace() && !r.endsWith(" ")) {
                        perWord.append(' ');
                    }
                }
            }
            if (Utils.isNotEmpty(perWord)) {
                return perWord.toString().trim();
            }
        }

        return "";
    }

    private static void buildRomanizations(String lineId,
                                           Map<String, List<RomajiSyllable>> sidecarRoman,
                                           List<Word> words,
                                           Map<String, List<LyricsLine>> romanizations,
                                           int mainIndex, int bgCount) {
        // Keys may be "lang:lineId" or just "lineId" (no language)
        for (Map.Entry<String, List<RomajiSyllable>> entry : sidecarRoman.entrySet()) {
            String key = entry.getKey();
            String forId;
            String lang;

            final int sep = key.indexOf(':');
            if (sep > 0) {
                lang = key.substring(0, sep);
                forId = key.substring(sep + 1);
            } else {
                lang = null;
                forId = key;
            }

            if (!lineId.equals(forId)) continue;

            List<RomajiSyllable> sidecar = entry.getValue();
            if (sidecar.isEmpty()) continue;

            if (sidecar.size() == 1 && sidecar.get(0).startMs() == 0 && sidecar.get(0).endMs() == 0) {
                continue;
            }

            List<Word> alignedWords = new ArrayList<>(words);
            alignRomajiToWords(alignedWords, sidecar);

            StringBuilder sb = new StringBuilder();
            for (Word w : alignedWords) {
                if (w.romaji() != null && !w.romaji().isEmpty()) {
                    sb.append(w.romaji());
                    if (w.endsWithSpace() && !w.romaji().endsWith(" ")) {
                        sb.append(' ');
                    }
                }
            }
            String text = sb.toString().trim();
            String langKey = lang != null ? lang : "romaji";
            List<LyricsLine> langLines = derivedLines(romanizations, langKey, mainIndex);
            if (langLines.size() == mainIndex) {
                String rawSidecar = buildLineRomaji(words, sidecar);
                String bestText = !rawSidecar.isEmpty() ? rawSidecar : text;
                String lineContent = (!bestText.isEmpty() && LyricsRomanizer.isPurelyLatinScript(bestText)) ? bestText : "";
                langLines.add(new LyricsLine(LyricsLine.NO_TIME, lineContent));
            }
        }
        padDerivedTo(romanizations, mainIndex + 1 + bgCount);
    }

    /**
     * Adds the text of each language to the lines of the language.
     *
     * @param inlineTexts The text by language, or null for none.
     * @param index       Index the added line has, unless there are more lines already.
     */
    private static void addInlineLines(Map<String, List<LyricsLine>> derived, String langPrefix,
                                       @Nullable Map<String, String> inlineTexts, int index) {
        if (inlineTexts == null) {
            return;
        }
        for (Map.Entry<String, String> entry : inlineTexts.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                derivedLines(derived, langPrefix + entry.getKey(), index)
                        .add(new LyricsLine(LyricsLine.NO_TIME, entry.getValue()));
            }
        }
    }

    /**
     * @return The lines of the language, filled up with empty lines to the size.
     */
    private static List<LyricsLine> derivedLines(Map<String, List<LyricsLine>> derived, String lang, int size) {
        List<LyricsLine> lines = derived.computeIfAbsent(lang, key -> new ArrayList<>());
        padTo(lines, size);
        return lines;
    }

    private static void padDerivedTo(Map<String, List<LyricsLine>> derived, int size) {
        for (List<LyricsLine> lines : derived.values()) {
            padTo(lines, size);
        }
    }

    private static void padTo(List<LyricsLine> lines, int size) {
        while (lines.size() < size) {
            lines.add(new LyricsLine(LyricsLine.NO_TIME, ""));
        }
    }

    private static void buildTranslations(String lineId,
                                          Map<String, SidecarTranslation> sidecarTrans,
                                          Map<String, List<LyricsLine>> translations, int mainIndex, int bgCount) {

        Map<String, SidecarTranslation> mainByLang = new HashMap<>();
        Map<String, SidecarTranslation> bgByLang = new HashMap<>();

        for (Map.Entry<String, SidecarTranslation> entry : sidecarTrans.entrySet()) {
            String key = entry.getKey();
            final int sep = key.indexOf(':');
            if (sep < 0) continue;
            String lang = key.substring(0, sep);
            String forId = key.substring(sep + 1);
            if (!lineId.equals(forId)) continue;

            SidecarTranslation st = entry.getValue();
            mainByLang.put(lang, st);
            if (st.bgText() != null) {
                bgByLang.put(lang, st);
            }
        }

        for (Map.Entry<String, SidecarTranslation> entry : mainByLang.entrySet()) {
            String lang = entry.getKey();
            SidecarTranslation st = entry.getValue();
            List<LyricsLine> langLines = derivedLines(translations, lang, mainIndex);
            if (langLines.size() == mainIndex) {
                langLines.add(new LyricsLine(LyricsLine.NO_TIME, st.text(), st.words()));
            }
        }

        for (Map.Entry<String, SidecarTranslation> entry : bgByLang.entrySet()) {
            String lang = "bg:" + entry.getKey();
            SidecarTranslation st = entry.getValue();
            final int firstBg = mainIndex + 1;
            List<LyricsLine> langLines = derivedLines(translations, lang, firstBg);
            if (langLines.size() == firstBg) {
                String bgText = st.bgText() == null ? "" : st.bgText();
                langLines.add(bgText.isEmpty()
                        ? new LyricsLine(LyricsLine.NO_TIME, "")
                        : new LyricsLine(LyricsLine.NO_TIME, bgText, st.bgWords()));
            }
        }

        padDerivedTo(translations, mainIndex + 1 + bgCount);
    }

    private static String readTextContent(XmlPullParser p)
            throws XmlPullParserException, IOException {
        StringBuilder sb = new StringBuilder();
        int depth = 1;
        while (depth > 0) {
            final int event = p.next();
            if (event == XmlPullParser.END_DOCUMENT) {
                break;
            }
            if (event == XmlPullParser.START_TAG) {
                depth++;
            } else if (event == XmlPullParser.END_TAG) {
                depth--;
            } else if (event == XmlPullParser.TEXT) {
                String text = p.getText();
                if (text != null) {
                    sb.append(text);
                }
            }
        }
        return sb.toString();
    }

    private static void skipElement(XmlPullParser p)
            throws XmlPullParserException, IOException {
        int depth = 1;
        while (depth > 0) {
            final int event = p.next();
            if (event == XmlPullParser.END_DOCUMENT) {
                break;
            }
            if (event == XmlPullParser.START_TAG) {
                depth++;
            } else if (event == XmlPullParser.END_TAG) {
                depth--;
            }
        }
    }

    public static long parseTime(@Nullable String raw) {
        return parseTime(raw, DEFAULT_FRAME_RATE);
    }

    /**
     * Parse a TTML time expression to milliseconds.
     *
     * @param raw       The raw time string (begin/end/dur attribute value).
     * @param frameRate Frames per second of the document, for SMPTE timecode.
     * @return Milliseconds, or 0 if the value cannot be parsed or is "indefinite".
     */
    private static long parseTime(@Nullable String raw, int frameRate) {
        if (raw == null || raw.isEmpty()) return 0;
        String trimmed = raw.trim();

        // "indefinite" means the timing is not known yet.
        if (INDEFINITE.equalsIgnoreCase(trimmed)) {
            return 0;
        }

        Matcher sm = TIME_SMPTE.matcher(trimmed);
        if (sm.matches()) {
            final long seconds = Long.parseLong(Objects.requireNonNull(sm.group(1))) * 3600
                    + Long.parseLong(Objects.requireNonNull(sm.group(2))) * 60
                    + Long.parseLong(Objects.requireNonNull(sm.group(3)));
            return seconds * 1000 + (long) (Double.parseDouble(Objects.requireNonNull(sm.group(4))) * 1000 / frameRate);
        }

        // Try colon-separated format first: HH:MM:SS.mmm or MM:SS.mmm
        Matcher cm = TIME_COLON.matcher(trimmed);
        if (cm.matches()) {
            String g1 = cm.group(1); // hours (HH:MM:SS) or minutes (MM:SS)
            String g2 = cm.group(2); // minutes (HH:MM:SS only)
            // Seconds are the only mandatory group of TIME_COLON.
            final double sec = Double.parseDouble(Objects.requireNonNull(cm.group(3)));
            if (g1 != null && g2 != null) {
                // HH:MM:SS.mmm
                return (long) ((Integer.parseInt(g1) * 3600L + Integer.parseInt(g2) * 60L + sec) * 1000);
            } else if (g1 != null) {
                // MM:SS.mmm, g1=minutes
                return (long) ((Integer.parseInt(g1) * 60L + sec) * 1000);
            } else {
                // SS.mmm
                return (long) (sec * 1000);
            }
        }

        // Try unit-suffixed format: 3.5s, 100ms, etc.
        Matcher m = TIME_UNIT.matcher(trimmed);
        if (m.find()) {
            final double value = Double.parseDouble(Objects.requireNonNull(m.group(1)));
            return switch (Objects.requireNonNull(m.group(2))) {
                case "ms" -> (long) value;
                case "m" -> (long) (value * 60_000);
                case "h" -> (long) (value * 3_600_000);
                default -> (long) (value * 1000); // "s"
            };
        }

        // Fallback: bare decimal number treated as seconds
        try {
            return (long) (Double.parseDouble(trimmed) * 1000);
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Could not parse TTML time string: " + trimmed, ex);
            return 0;
        }
    }

    private static int parseFrameRate(@Nullable String raw) {
        if (raw == null) {
            return DEFAULT_FRAME_RATE;
        }
        try {
            final int frameRate = Integer.parseInt(raw.trim());
            return frameRate > 0 ? frameRate : DEFAULT_FRAME_RATE;
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Could not parse TTML frame rate: " + raw, ex);
            return DEFAULT_FRAME_RATE;
        }
    }

    /**
     * Whether a span has usable timing information: a non-null begin that is not
     * "indefinite", plus either an end or a dur attribute.
     */
    private static boolean hasTiming(@Nullable String beginRaw,
                                     @Nullable String endRaw,
                                     @Nullable String durRaw) {
        if (beginRaw == null || INDEFINITE.equalsIgnoreCase(beginRaw.trim())) {
            return false;
        }
        return endRaw != null || durRaw != null;
    }

    /**
     * Resolve the end time of a span: use the {@code end} attribute if present,
     * otherwise compute {@code begin + dur}. Returns 0 if neither is available.
     */
    private static long resolveEndTime(long beginMs,
                                       @Nullable String endRaw,
                                       @Nullable String durRaw,
                                       int frameRate) {
        if (endRaw != null) {
            return parseTime(endRaw, frameRate);
        }
        if (durRaw != null) {
            return beginMs + parseTime(durRaw, frameRate);
        }
        return 0;
    }

    private static String normalizeTextRaw(String s) {
        return MULTI_SPACE.matcher(s).replaceAll(" ");
    }

    private static String normalizeText(String s) {
        return normalizeTextRaw(s).trim();
    }

    /** The tts:ruby role an HTML style ruby element stands for, or null for any other element. */
    @Nullable
    private static String htmlRubyRole(String local) {
        return switch (local) {
            case "ruby" -> "container";
            case "rb" -> "base";
            case "rtc" -> "textContainer";
            case "rt" -> "text";
            default -> null;
        };
    }

    private static String localName(String name) {
        final int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    private static boolean isMetaNamespace(XmlPullParser p) {
        String ns = p.getNamespace();
        if (NS_AMLL.equals(ns) || NS_COMPOSER.equals(ns) || NS_COMPOSER_LEGACY.equals(ns)) {
            return true;
        }
        String raw = p.getName();
        return raw != null && raw.startsWith("composer:");
    }

    private static void collectMetaCredit(XmlPullParser p, List<String> credits) {
        String ns = p.getNamespace();
        String key = getAttr(p, ns, "key", "key");
        String value = getAttr(p, ns, "value", "value");
        if (key == null || value == null || key.isEmpty() || value.isEmpty()) {
            return;
        }
        Set<String> excluded = NS_AMLL.equals(ns) ? AMLL_EXCLUDED_KEYS : COMPOSER_EXCLUDED_KEYS;
        if (!excluded.contains(key)) {
            credits.add(key + ": " + value.trim());
        }
    }

    @Nullable
    private static String readSongPart(XmlPullParser p) {
        String part = getLyricAttr(p, "songPart", "itunes:songPart");
        if (part == null || part.trim().isEmpty()) {
            part = getAttr(p, NS_ITUNES, "song-part", "itunes:song-part");
        }
        if (part == null) return null;

        String trimmed = part.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * lrc.red is matched first: the document may also carry Apple's spelling, which the local-name
     * fallback would otherwise let win.
     */
    @Nullable
    private static String getLyricAttr(XmlPullParser p, String local, @Nullable String fallbackQName) {
        String lrcRed = getAttr(p, NS_LRC_RED, local, null);
        return lrcRed != null ? lrcRed : getAttr(p, NS_ITUNES, local, fallbackQName);
    }

    private static String getAttr(XmlPullParser p, @Nullable String ns,
                                  String local, @Nullable String fallbackQName) {
        if (ns != null) {
            String val = p.getAttributeValue(ns, local);
            if (val != null) return val;
        }
        if (fallbackQName != null) {
            String val = p.getAttributeValue(null, fallbackQName);
            if (val != null) return val;
        }
        for (int i = 0, n = p.getAttributeCount(); i < n; i++) {
            String name = p.getAttributeName(i);
            if (name != null) {
                final int colon = name.indexOf(':');
                String attrLocal = colon >= 0 ? name.substring(colon + 1) : name;
                if (attrLocal.equals(local)) {
                    return p.getAttributeValue(i);
                }
            }
        }
        return null;
    }

    @Nullable
    public static Lyrics ttmlToLyrics(String ttml, String providerName,
                                      @Nullable String sourceUrl) {
        if (ttml == null || ttml.isEmpty()) return null;
        TtmlResult result = parse(ttml);
        if (result == null || result.lines().isEmpty()) return null;

        final int offsetMs = result.offsetMs();
        List<LyricsLine> shiftedLines = shiftLines(result.lines(), offsetMs);
        List<LyricsLine> shiftedRoman = shiftLines(result.romanization(), offsetMs);
        Map<String, List<LyricsLine>> shiftedTrans = shiftLineMap(result.translations(), offsetMs);
        Map<String, List<LyricsLine>> shiftedRoma = shiftLineMap(result.romanizations(), offsetMs);

        boolean synced = shiftedLines.stream()
                .anyMatch(line -> line.startTimeMs() != LyricsLine.NO_TIME);

        String finalProvider = (providerName != null && !providerName.isEmpty())
                ? providerName : (result.source() != null ? result.source() : "");
        String finalSourceUrl = (sourceUrl != null && !sourceUrl.isEmpty())
                ? sourceUrl : result.sourceUrl();

        return new Lyrics(shiftedLines, finalProvider, synced,
                shiftedRoman, shiftedTrans, shiftedRoma,
                result.songwriters(), result.credits(),
                ttml, "ttml", finalSourceUrl,
                result.about(), result.agentNames());
    }

    private static LyricsLine shiftLine(LyricsLine line, int offsetMs) {
        if (offsetMs == 0) return line;
        List<Word> shiftedWords = line.words();
        if (!shiftedWords.isEmpty()) {
            List<Word> newWords = new ArrayList<>(shiftedWords.size());
            for (Word w : shiftedWords) {
                newWords.add(new Word(w.startMs() + offsetMs, w.endMs() + offsetMs,
                        w.text(), w.romaji(), w.endsWithSpace(), w.ruby()));
            }
            shiftedWords = newWords;
        }
        long newStart = line.startTimeMs() != LyricsLine.NO_TIME
                ? line.startTimeMs() + offsetMs : LyricsLine.NO_TIME;
        long newEnd = line.endTimeMs() != LyricsLine.NO_TIME
                ? line.endTimeMs() + offsetMs : LyricsLine.NO_TIME;
        return new LyricsLine(newStart, newEnd, line.text(), shiftedWords,
                line.agentId(), line.isDuet(), line.isBG(), line.songPart());
    }

    private static List<LyricsLine> shiftLines(@Nullable List<LyricsLine> lines, int offsetMs) {
        if (lines == null || offsetMs == 0) return lines;
        List<LyricsLine> shifted = new ArrayList<>(lines.size());
        for (LyricsLine line : lines) {
            shifted.add(shiftLine(line, offsetMs));
        }
        return shifted;
    }

    private static Map<String, List<LyricsLine>> shiftLineMap(
            @Nullable Map<String, List<LyricsLine>> map, int offsetMs) {
        if (map == null || offsetMs == 0) return map;
        Map<String, List<LyricsLine>> shifted = new HashMap<>(map.size());
        for (Map.Entry<String, List<LyricsLine>> entry : map.entrySet()) {
            shifted.put(entry.getKey(), shiftLines(entry.getValue(), offsetMs));
        }
        return shifted;
    }

    @Nullable
    private static List<String> combineCreditLists(@Nullable List<String> first,
                                                   @Nullable List<String> second) {
        if (first == null && second == null) {
            return null;
        }
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        List<String> combined = new ArrayList<>(first);
        combined.addAll(second);
        return combined;
    }

    private record HeadMetadata(
            List<String> songwriters,
            List<String> amllCredits,
            List<String> morpheCredits,
            List<String> standardCredits,
            Map<String, AgentInfo> agentTypes,
            Map<String, List<RomajiSyllable>> sidecarRoman,
            Map<String, SidecarTranslation> sidecarTrans,
            @Nullable String desc,
            @Nullable String morpheSource,
            @Nullable String morpheSourceUrl,
            int offsetMs) {
    }

    public record TtmlResult(List<LyricsLine> lines,
                             @Nullable List<LyricsLine> romanization,
                             @Nullable Map<String, List<LyricsLine>> translations,
                             @Nullable Map<String, List<LyricsLine>> romanizations,
                             @Nullable List<String> songwriters,
                             @Nullable List<String> credits,
                             @Nullable Map<String, String> agentNames,
                             @Nullable String about,
                             @Nullable String source,
                             @Nullable String sourceUrl,
                             int offsetMs) {
    }

    private record RomajiSyllable(long startMs, long endMs, String text) {
    }

    private record AgentInfo(String type, @Nullable String name) {
    }

    private record SidecarTranslation(String text, @Nullable List<Word> words,
                                      @Nullable String bgText, @Nullable List<Word> bgWords) {
    }

    private record ParsedLine(long begin, long end, String text, List<Word> words,
                              List<LyricsLine> bgLines,
                              @Nullable String bgAgentId,
                              @Nullable Map<String, String> inlineTranslations,
                              @Nullable Map<String, String> inlineRomanizations,
                              @Nullable Map<String, String> bgInlineTranslations,
                              @Nullable Map<String, String> bgInlineRomanizations) {
    }
}
