package com.fullaicontr;

import org.junit.Test;
import java.nio.charset.CharacterCodingException;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class EditorFileFormatTest {
    @Test public void decodesBomAndNormalizesLineEndingsForEditing() throws Exception {
        byte[] source = {(byte) 0xff, (byte) 0xfe, 'a', 0, '\r', 0, '\n', 0, 'b', 0};
        EditorFileFormat.Decoded decoded = EditorFileFormat.decodeAuto(source);
        assertEquals("a\nb", decoded.text);
        assertEquals("UTF-16LE", decoded.encoding);
        assertEquals("\r\n", decoded.lineEnding);
    }

    @Test public void reencodesSelectedCharsetAndLineEnding() throws Exception {
        byte[] encoded = EditorFileFormat.encode("café\nnext", "ISO-8859-1", "\r\n", false);
        EditorFileFormat.Decoded decoded = EditorFileFormat.decode(encoded, "ISO-8859-1");
        assertEquals("café\nnext", decoded.text);
        assertEquals("\r\n", decoded.lineEnding);
    }

    @Test(expected = CharacterCodingException.class)
    public void rejectsCharactersUnrepresentableInSelectedEncoding() throws Exception {
        EditorFileFormat.encode("snowman ☃", "ISO-8859-1", "\n", false);
    }

    @Test public void supportsOptionalUtf8Bom() throws Exception {
        byte[] encoded = EditorFileFormat.encode("x", "UTF-8", "\n", true);
        assertArrayEquals(new byte[]{(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'x'}, encoded);
        assertTrue(EditorFileFormat.hasUtf8Bom(encoded));
        assertEquals("x", EditorFileFormat.decodeAuto(encoded).text);
    }
}
