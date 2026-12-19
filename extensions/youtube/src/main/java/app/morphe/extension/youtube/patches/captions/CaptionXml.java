/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.TransformerException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Collection;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/** Bounded, fail-closed srv3 reader shared by source capture and translated-caption repair. */
final class CaptionXml {
    static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final Pattern ENCODING =
            Pattern.compile(
                    "^\\s*<\\?xml\\s+[^?]*\\bencoding\\s*=\\s*(['\"])([^'\"]+)\\1",
                    Pattern.CASE_INSENSITIVE);

    private CaptionXml() {}

    static List<Element> children(Element parent) {
        List<Element> elements = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling())
            if (node instanceof Element) elements.add((Element) node);
        return elements;
    }

    /** The native ordinary-caption grid, shared by appearance and reflow policies. */
    static boolean isDefaultGrid(@Nullable String rows, @Nullable String columns) {
        return (rows == null || rows.equals("0") || rows.equals("2"))
                && (columns == null || columns.equals("0") || columns.equals("40"));
    }

    static boolean attributes(Element element, Collection<String> allowed) {
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++)
            if (!allowed.contains(attrs.item(i).getNodeName())) return false;
        return true;
    }

    static int integer(@Nullable String value, int fallback) {
        // Element.getAttribute returns an empty string for an absent attribute.
        if (value == null || value.isEmpty()) return fallback;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid numeric caption attribute");
            return fallback;
        }
    }

    static byte[] write(Document document) throws TransformerException {
        var transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        transformer.setOutputProperty(OutputKeys.INDENT, "no");
        var out = new ByteArrayOutputStream();
        transformer.transform(new DOMSource(document), new StreamResult(out));
        return out.toByteArray();
    }

    @Nullable
    static Document read(@Nullable byte[] input) {
        if (input == null || input.length == 0 || input.length > MAX_BYTES) return null;
        try {
            String source =
                    StandardCharsets.UTF_8
                            .newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(input))
                            .toString();
            if (source.startsWith("\uFEFF")) source = source.substring(1);
            Matcher encoding = ENCODING.matcher(source);
            //noinspection ConstantConditions
            if (encoding.find()
                    && !encoding.group(2).equalsIgnoreCase("UTF-8")
                    && !encoding.group(2).equalsIgnoreCase("UTF8")) return null;
            if (source.indexOf('\0') >= 0
                    || source.contains("<!DOCTYPE")
                    || source.contains("<!ENTITY")) return null;
            var builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            builder.setEntityResolver(
                    (publicId, systemId) -> {
                        throw new SAXException("External caption entity");
                    });
            builder.setErrorHandler(
                    new DefaultHandler() {
                        @Override
                        public void error(SAXParseException error) throws SAXException {
                            throw error;
                        }

                        @Override
                        public void fatalError(SAXParseException error) throws SAXException {
                            throw error;
                        }
                    });
            // Parse the same validated characters; the declaration cannot reinterpret bytes.
            Document document = builder.parse(new InputSource(new StringReader(source)));
            Element root = document.getDocumentElement();
            return root.getTagName().equals("timedtext") && root.getAttribute("format").equals("3")
                    ? document
                    : null;
        } catch (Exception ex) {
            Logger.printInfo(() -> "Unsupported caption document: " + ex.getClass().getSimpleName());
            return null;
        }
    }
}
