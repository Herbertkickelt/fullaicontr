package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.w3c.dom.Document;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringReader;
import java.io.StringWriter;
import org.xml.sax.InputSource;

/** Bounded local formatters for common structured-text editor buffers. */
final class EditorFormatting {
    private EditorFormatting() { }

    static String formatJson(String source) throws Exception {
        String text = source == null ? "" : source;
        JSONTokener tokener = new JSONTokener(text);
        Object value = tokener.nextValue();
        if (tokener.nextClean() != 0) throw new IllegalArgumentException("Trailing JSON content");
        if (value instanceof JSONObject) return ((JSONObject) value).toString(2);
        if (value instanceof JSONArray) return ((JSONArray) value).toString(2);
        if (value instanceof String) return JSONObject.quote((String) value);
        return value.toString();
    }

    static String formatXml(String source) throws Exception {
        String text = source == null ? "" : source;
        DocumentBuilderFactory documentFactory = DocumentBuilderFactory.newInstance();
        documentFactory.setNamespaceAware(true);
        documentFactory.setXIncludeAware(false);
        documentFactory.setExpandEntityReferences(false);
        documentFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        documentFactory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        documentFactory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        documentFactory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        documentFactory.setAttribute(
                "http://javax.xml.XMLConstants/property/accessExternalDTD", "");
        documentFactory.setAttribute(
                "http://javax.xml.XMLConstants/property/accessExternalSchema", "");
        Document document = documentFactory.newDocumentBuilder()
                .parse(new InputSource(new StringReader(text)));

        TransformerFactory transformerFactory = TransformerFactory.newInstance();
        transformerFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        transformerFactory.setAttribute(
                "http://javax.xml.XMLConstants/property/accessExternalDTD", "");
        transformerFactory.setAttribute(
                "http://javax.xml.XMLConstants/property/accessExternalStylesheet", "");
        Transformer transformer = transformerFactory.newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION,
                text.trim().startsWith("<?xml") ? "no" : "yes");
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
        StringWriter output = new StringWriter();
        transformer.transform(new DOMSource(document), new StreamResult(output));
        return output.toString().trim();
    }

    static String formatWhitespace(String source) {
        if (source == null || source.isEmpty()) return "";
        String newline = source.contains("\r\n") ? "\r\n" : "\n";
        String normalized = source.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        StringBuilder formatted = new StringBuilder(normalized.length());
        int lastContentLine = lines.length - 1;
        while (lastContentLine >= 0 && lines[lastContentLine].trim().isEmpty()) lastContentLine--;
        for (int i = 0; i <= lastContentLine; i++) {
            int end = lines[i].length();
            while (end > 0 && (lines[i].charAt(end - 1) == ' '
                    || lines[i].charAt(end - 1) == '\t')) end--;
            formatted.append(lines[i], 0, end).append(newline);
        }
        return formatted.toString();
    }
}
