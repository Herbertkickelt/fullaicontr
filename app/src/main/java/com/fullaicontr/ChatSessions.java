package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Multi-Konversationen (Phase A2): verwaltet den Chat-Sessions-State als reine JSON-Logik
 * (JVM-testbar, keine Android-Abhängigkeit). Persistiert wird das komplette State-JSON
 * über {@link Prefs#getChatSessions()}/{@link Prefs#setChatSessions(String)} unter dem
 * Key {@code chat_sessions}.
 *
 * <p>Schema: {@code {"active":"<id>","sessions":[{"id","title","createdAt","updatedAt","historyJson"}]}}
 * – Timestamps als Millis-Strings, {@code historyJson} ist das {@link ChatMessage}-Array
 * derselben Session (gleiche Serialisierung wie {@code chat_history}).</p>
 *
 * <p>Invarianten:
 * <ul>
 *   <li>IDs müssen {@code [A-Za-z0-9_-]{1,64}} sein – {@link #create(String)} generiert selbst
 *       (nanoTime-Hex); {@link #get(String)}/{@link #setActive(String)} mit ungültiger/unbekannter
 *       ID liefern {@code null} bzw. werden ignoriert.</li>
 *   <li>{@link #setHistory(String, String)} validiert, dass {@code historyJson} ein JSONArray
 *       ist, und stößt {@code updatedAt} auf "jetzt" (dadurch wandert die Session in
 *       {@link #list()} nach oben).</li>
 *   <li>{@link #delete(String)} einer aktiven Session macht die erste verbleibende
 *       (neueste) aktiv; ist keine mehr übrig, wird {@code active} auf {@code ""} gesetzt.</li>
 *   <li>Kaputter/leerer State-JSON im Konstruktor ergibt einen leeren State.</li>
 * </ul></p>
 */
public class ChatSessions {

    /** Zulässige Session-IDs (Path-Traversal/Injection-Schutz). */
    private static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    /** Fallback-Titel (leerer/leerer erster Nutzer-Text, FAB). */
    public static final String DEFAULT_TITLE = "Neuer Chat";
    /** Titel-Kürzungslimit (erster Nutzer-Text). */
    private static final int TITLE_MAX = 40;

    private static final String EMPTY_ACTIVE = "";

    private String activeId = EMPTY_ACTIVE;
    private final List<Session> sessions = new ArrayList<>();

    /** Eine Konversation. Timestamps als Millis-Strings (JSON-freundlich, sortierbar). */
    public static class Session {
        public String id, title, createdAt, updatedAt, historyJson;
    }

    /**
     * Lädt den State aus JSON. Kaputter/leerer Input ({@code null}, kein Objekt, Sessions kein
     * Array) ergibt einen leeren State; einzelne kaputte Session-Einträge werden übersprungen,
     * Einträge ohne gültige ID verworfen, fehlende Felder mit Defaults befüllt, Doppel-IDs
     * dedupliziert (erster Eintrag gewinnt).
     */
    public ChatSessions(String stateJson) {
        if (stateJson == null || stateJson.trim().isEmpty()) return;
        try {
            JSONObject root = new JSONObject(stateJson);
            String a = root.optString("active", EMPTY_ACTIVE);
            if (validId(a)) activeId = a;
            JSONArray arr = root.optJSONArray("sessions");
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                if (!validId(id) || get(id) != null) continue;   // ungültig oder Doppel-ID
                Session s = new Session();
                s.id = id;
                s.title = normalizeTitle(o.optString("title", ""));
                s.createdAt = o.optString("createdAt", "0");
                s.updatedAt = o.optString("updatedAt", s.createdAt);
                String h = o.optString("historyJson", "[]");
                s.historyJson = (h == null || h.isEmpty()) ? "[]" : h;
                sessions.add(s);
            }
        } catch (JSONException ignored) {
            // kaputter State → leer
        }
    }

    /** Serialisiert den kompletten State (Sessions in {@link #list()}-Reihenfolge). */
    public String toJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("active", activeId);
            JSONArray arr = new JSONArray();
            for (Session s : list()) arr.put(toJson(s));
            root.put("sessions", arr);
            return root.toString();
        } catch (JSONException e) {
            return "{\"active\":\"\",\"sessions\":[]}";   // kann praktisch nicht passieren
        }
    }

    /** Alle Sessions, {@code updatedAt} absteigend (neueste zuerst). */
    public List<Session> list() {
        List<Session> out = new ArrayList<>(sessions);
        Collections.sort(out, new Comparator<Session>() {
            @Override public int compare(Session a, Session b) {
                return Long.compare(parseMillis(b.updatedAt), parseMillis(a.updatedAt));
            }
        });
        return out;
    }

    /** Session zur ID, {@code null} bei ungültiger/Unbekannter ID. */
    public Session get(String id) {
        if (!validId(id)) return null;
        for (Session s : sessions) if (s.id.equals(id)) return s;
        return null;
    }

    /** Legt eine neue Konversation an (frische nanoTime-Hex-ID, leere Historie); liefert die ID. */
    public String create(String title) {
        Session s = new Session();
        s.id = freshId();
        s.title = normalizeTitle(title);
        String now = String.valueOf(System.currentTimeMillis());
        s.createdAt = now;
        s.updatedAt = now;
        s.historyJson = "[]";
        sessions.add(s);
        return s.id;
    }

    /** Löscht die Session; war sie aktiv, wird die erste verbleibende (neueste) aktiv – oder "". */
    public void delete(String id) {
        Session s = get(id);
        if (s == null) return;
        boolean wasActive = s.id.equals(activeId);
        sessions.remove(s);
        if (wasActive) {
            List<Session> rest = list();
            activeId = rest.isEmpty() ? EMPTY_ACTIVE : rest.get(0).id;
        }
    }

    /** Setzt den Titel (leer → Fallback "Neuer Chat"); unbekannte IDs werden ignoriert. */
    public void rename(String id, String newTitle) {
        Session s = get(id);
        if (s == null) return;
        s.title = normalizeTitle(newTitle);
    }

    /** Ersetzt die Historie (muss JSONArray-JSON sein) und stößt updatedAt auf "jetzt". */
    public void setHistory(String id, String historyJson) {
        Session s = get(id);
        if (s == null || historyJson == null) return;
        try {
            new JSONArray(historyJson);
        } catch (JSONException e) {
            return;   // kaputte Historie nicht übernehmen
        }
        s.historyJson = historyJson;
        s.updatedAt = String.valueOf(System.currentTimeMillis());
    }

    /** Aktive Session-ID ({@code ""} = keine). */
    public String activeId() { return activeId; }

    /** Aktiviert eine existierende, gültige Session; alles andere wird ignoriert. */
    public void setActive(String id) {
        if (get(id) == null) return;
        activeId = id;
    }

    /** Titel aus dem ersten Nutzer-Text: gekürzt auf 40 Zeichen (oder Fallback-Titel). */
    public static String newTitle(String firstUserText) {
        if (firstUserText == null) return DEFAULT_TITLE;
        String t = firstUserText.replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return DEFAULT_TITLE;
        return t.length() <= TITLE_MAX ? t : t.substring(0, TITLE_MAX);
    }

    // ---------- interne Helfer ----------

    private static boolean validId(String id) {
        return id != null && ID_PATTERN.matcher(id).matches();
    }

    private static long parseMillis(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return 0L; }
    }

    private static String normalizeTitle(String title) {
        if (title == null) return DEFAULT_TITLE;
        String t = title.trim();
        return t.isEmpty() ? DEFAULT_TITLE : t;
    }

    private String freshId() {
        String id;
        do { id = Long.toHexString(System.nanoTime()); } while (get(id) != null);
        return id;
    }

    private static JSONObject toJson(Session s) throws JSONException {
        return new JSONObject()
                .put("id", s.id)
                .put("title", s.title)
                .put("createdAt", s.createdAt)
                .put("updatedAt", s.updatedAt)
                .put("historyJson", s.historyJson);
    }
}
