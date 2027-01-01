package com.fullaicontr;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.assertEquals;

public class EditorSymbolsTest {
    @Test public void findsOrderedTypesAndMethodsButNotCallsOrAbstractDeclarations() {
        List<EditorSymbols.Symbol> symbols = EditorSymbols.find(
                "public class Main {\n"
                        + "    void run() {\n"
                        + "        call();\n"
                        + "    }\n"
                        + "    int value();\n"
                        + "}\n"
                        + "interface Api {");

        assertEquals(3, symbols.size());
        assertEquals("Main", symbols.get(0).name);
        assertEquals("run", symbols.get(1).name);
        assertEquals("Api", symbols.get(2).name);
        assertEquals(7, symbols.get(2).line);
    }

    @Test public void returnsNoSymbolsForNullOrPlainText() {
        assertEquals(0, EditorSymbols.find(null).size());
        assertEquals(0, EditorSymbols.find("call();\nvalue = 1;").size());
    }
}
