/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.codec;

import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.PortInfo;

import java.util.Map;

/**
 * XML, written directly.
 * <p>
 * Hand-writing this rather than using jackson-dataformat-xml keeps woodstox and stax2-api out of the
 * dependency tree - which is the point of the exercise - and makes the exact byte output, including the
 * attribute-versus-element choices, explicit and reviewable. The document shape is small and flat: elements,
 * two attributes, no namespaces, no mixed content beyond the port elements.
 */
final class XmlWireWriter implements WireWriter {

    private final StringBuilder out = new StringBuilder(512);

    @Override
    public void beginObject(String name) {
        if (name != null) {
            out.append('<').append(name).append('>');
        }
    }

    @Override
    public void endObject(String name) {
        if (name != null) {
            out.append("</").append(name).append('>');
        }
    }

    @Override
    public void optionalString(String name, String value) {
        if (value != null) {
            out.append('<').append(name).append('>');
            escape(value);
            out.append("</").append(name).append('>');
        }
    }

    @Override
    public void number(String name, long value) {
        out.append('<').append(name).append('>').append(value).append("</").append(name).append('>');
    }

    @Override
    public void bool(String name, boolean value) {
        out.append('<').append(name).append('>').append(value).append("</").append(name).append('>');
    }

    @Override
    public void port(String name, PortInfo port) {
        out.append('<').append(name).append(' ').append(WireConstants.PORT_ENABLED_ATTRIBUTE).append("=\"")
            .append(port.enabled()).append("\">").append(port.port())
            .append("</").append(name).append('>');
    }

    @Override
    public void dataCenterInfo(DataCenterInfo dataCenterInfo) {
        out.append("<dataCenterInfo ").append(WireConstants.TYPE_DISCRIMINATOR_XML).append("=\"");
        escape(WireConstants.DATA_CENTER_INFO_CLASS);
        out.append("\"><name>").append(dataCenterInfo.name().wireName()).append("</name></dataCenterInfo>");
    }

    @Override
    public void metadata(Map<String, String> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            out.append("<metadata/>");
            return;
        }
        out.append("<metadata>");
        for (Map.Entry<String, String> entry : metadata.entrySet()) {
            // The key becomes an element name, so a registrant-supplied key containing '>' or a space
            // would otherwise close or corrupt the element and make the whole document unparseable for
            // every XML client. Valid XML names (dots and hyphens included, as the captured wire
            // contract uses) pass through unchanged; anything else is encoded to a well-formed name.
            String name = xmlName(entry.getKey());
            out.append('<').append(name).append('>');
            escape(entry.getValue());
            out.append("</").append(name).append('>');
        }
        out.append("</metadata>");
    }

    /**
     * A well-formed XML element name for a metadata key.
     * <p>
     * Any character that is not a legal XML name character (and the first character when it is not a
     * legal name start) is replaced by {@code _x<hex>_}. A key that is already a valid name is returned
     * byte-for-byte, so the wire contract for every key APIML itself writes is untouched.
     */
    private static String xmlName(String key) {
        if (key == null || key.isEmpty()) {
            return "_x0_";
        }
        boolean valid = true;
        for (int i = 0; i < key.length() && valid; i++) {
            char c = key.charAt(i);
            valid = i == 0 ? isNameStart(c) : isNameChar(c);
        }
        if (valid) {
            return key;
        }
        StringBuilder encoded = new StringBuilder(key.length() + 8);
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (i == 0 ? isNameStart(c) : isNameChar(c)) {
                encoded.append(c);
            } else {
                encoded.append("_x").append(Integer.toHexString(c)).append('_');
            }
        }
        return encoded.toString();
    }

    private static boolean isNameStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isNameChar(char c) {
        return isNameStart(c) || Character.isDigit(c) || c == '.' || c == '-' || c == '\u00B7';
    }

    @Override
    public void beginArray(String name) {
        // XML repeats the element rather than wrapping a list, so there is no array marker to write.
    }

    @Override
    public void endArray() {
        // See beginArray.
    }

    @Override
    public void beginArrayElement(String name) {
        out.append('<').append(name).append('>');
    }

    @Override
    public void endArrayElement(String name) {
        out.append("</").append(name).append('>');
    }

    @Override
    public boolean metadataBeforeTimestamps() {
        return true;
    }

    @Override
    public String result() {
        return out.toString();
    }

    @Override
    public void close() {
        // Nothing to release.
    }

    private void escape(String value) {
        // XML 1.0 forbids most control characters outright - not merely as literals. Emitting one
        // (a NUL or BEL in a metadata value, say) makes the whole document unparseable.
        value.codePoints()
            .filter(XmlWireWriter::isXmlChar)
            .forEach(this::appendEscaped);
    }

    private void appendEscaped(int codePoint) {
        switch (codePoint) {
            case '&' -> out.append("&amp;");
            case '<' -> out.append("&lt;");
            case '>' -> out.append("&gt;");
            case '"' -> out.append("&quot;");
            case '\'' -> out.append("&apos;");
            default -> out.appendCodePoint(codePoint);
        }
    }

    private static boolean isXmlChar(int codePoint) {
        return codePoint == 0x9 || codePoint == 0xA || codePoint == 0xD
            || (codePoint >= 0x20 && codePoint <= 0xD7FF)
            || (codePoint >= 0xE000 && codePoint <= 0xFFFD)
            || (codePoint >= 0x10000 && codePoint <= 0x10FFFF);
    }

}
