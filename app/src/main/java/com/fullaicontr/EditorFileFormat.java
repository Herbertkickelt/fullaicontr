package com.fullaicontr;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;

/** Strict text decoding and newline conversion for editor buffers. */
final class EditorFileFormat {
    private EditorFileFormat() { }

    static Decoded decodeAuto(byte[] bytes) throws CharacterCodingException {
        String encoding = detectEncoding(bytes);
        return decode(bytes, encoding);
    }

    static Decoded decode(byte[] bytes, String encoding) throws CharacterCodingException {
        if (bytes == null) throw new IllegalArgumentException("Dateiinhalt fehlt");
        String charsetName = encoding == null || encoding.isEmpty() ? "UTF-8" : encoding;
        Charset charset = Charset.forName(charsetName);
        int offset = bomLength(bytes, charsetName);
        String decoded = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
        String lineEnding = detectLineEnding(decoded);
        String normalized = decoded.replace("\r\n", "\n").replace('\r', '\n');
        if (normalized.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Binärdatei kann nicht im Texteditor geöffnet werden");
        return new Decoded(normalized, charsetName, lineEnding);
    }

    static byte[] encode(String text, String encoding, String lineEnding, boolean includeBom)
            throws CharacterCodingException {
        String normalized = text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
        String separator = "\n".equals(lineEnding) || "\r\n".equals(lineEnding)
                || "\r".equals(lineEnding) ? lineEnding : "\n";
        String output = "\n".equals(separator) ? normalized : normalized.replace("\n", separator);
        String charsetName = encoding == null || encoding.isEmpty() ? "UTF-8" : encoding;
        ByteBuffer encoded = Charset.forName(charsetName).newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(java.nio.CharBuffer.wrap(output));
        int bomBytes = includeBom && "UTF-8".equalsIgnoreCase(charsetName) ? 3 : 0;
        byte[] result = new byte[encoded.remaining() + bomBytes];
        if (bomBytes > 0) {
            result[0] = (byte) 0xef;
            result[1] = (byte) 0xbb;
            result[2] = (byte) 0xbf;
        }
        encoded.get(result, bomBytes, encoded.remaining());
        return result;
    }

    static String detectEncoding(byte[] bytes) {
        if (bytes != null && bytes.length >= 3 && (bytes[0] & 0xff) == 0xef
                && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf) return "UTF-8";
        if (bytes != null && bytes.length >= 2 && (bytes[0] & 0xff) == 0xff
                && (bytes[1] & 0xff) == 0xfe) return "UTF-16LE";
        if (bytes != null && bytes.length >= 2 && (bytes[0] & 0xff) == 0xfe
                && (bytes[1] & 0xff) == 0xff) return "UTF-16BE";
        return "UTF-8";
    }

    static boolean hasUtf8Bom(byte[] bytes) {
        return bytes != null && bytes.length >= 3 && (bytes[0] & 0xff) == 0xef
                && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf;
    }

    private static int bomLength(byte[] bytes, String encoding) {
        if (bytes.length >= 3 && "UTF-8".equalsIgnoreCase(encoding)
                && (bytes[0] & 0xff) == 0xef && (bytes[1] & 0xff) == 0xbb
                && (bytes[2] & 0xff) == 0xbf) return 3;
        if (bytes.length >= 2 && "UTF-16LE".equalsIgnoreCase(encoding)
                && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xfe) return 2;
        if (bytes.length >= 2 && "UTF-16BE".equalsIgnoreCase(encoding)
                && (bytes[0] & 0xff) == 0xfe && (bytes[1] & 0xff) == 0xff) return 2;
        return 0;
    }

    private static String detectLineEnding(String text) {
        int lf = text.indexOf('\n');
        int cr = text.indexOf('\r');
        if (cr >= 0 && (lf < 0 || cr < lf))
            return cr + 1 < text.length() && text.charAt(cr + 1) == '\n' ? "\r\n" : "\r";
        return "\n";
    }

    static final class Decoded {
        final String text;
        final String encoding;
        final String lineEnding;
        Decoded(String text, String encoding, String lineEnding) {
            this.text = text;
            this.encoding = encoding;
            this.lineEnding = lineEnding;
        }
    }
}
