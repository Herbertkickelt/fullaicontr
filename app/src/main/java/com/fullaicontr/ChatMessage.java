package com.fullaicontr;
import java.util.Date;
public class ChatMessage {
    public static final int TYPE_USER = 0, TYPE_ASSISTANT = 1, TYPE_SYSTEM = 2, TYPE_TOOL = 3;
    public int type;
    public String text;
    public boolean isError;
    public Date timestamp;

    /** 🖼 Bild-Anhang (Vision): Base64 (NO_WRAP), null = kein Bild. Nur in-memory –
     *  saveHistory serialisiert das Feld NICHT (zu groß für die Persistenz). */
    public String imageBase64;

    // Agent-Modus (DESIGN.md §12): Tool-Karte im Chat. toolStatus: 0=running, 1=ok, 2=fail.
    public String toolName, toolArgsSummary, toolDetail, toolDiff;
    public int toolStatus;

    public ChatMessage(int type, String text, boolean isError) {
        this.type = type;
        this.text = text;
        this.isError = isError;
        this.timestamp = new Date();
    }
    public ChatMessage(int type, String text) {
        this(type, text, false);
    }
}
