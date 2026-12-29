package com.fullaicontr;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Lauf-State für Crash-Recovery/Session-Resume: beschreibt einen (ggf. noch laufenden)
 * Agent-Run samt dem 1:1 gespeicherten Prefs.getHistory()-JSON.
 *
 * Wird beim Lauf-Start mit status "running" gespeichert und nach Abschluss auf
 * "done" (oder "crashed") gesetzt. Bleibt der State beim App-Start auf "running",
 * wurde die App während des Laufs gekillt → gilt als crashed (siehe Prefs.hasCrashedRun()).
 *
 * Reine org.json-Logik ohne Android-Abhängigkeiten → JVM-testbar (#16).
 */
public final class AgentRunState {

    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_DONE = "done";
    public static final String STATUS_CRASHED = "crashed";

    public final String task;
    public final String provider;
    public final long startedAt;
    public final String status;      // "running" | "done" | "crashed"
    public final int historySize;
    /** Das gespeicherte Prefs.getHistory()-JSON, 1:1 als String durchgereicht. */
    public final String historyJson;

    public AgentRunState(String task, String provider, long startedAt, String status,
                         int historySize, String historyJson) {
        this.task = task == null ? "" : task;
        this.provider = provider == null ? "" : provider;
        this.startedAt = startedAt;
        this.status = status == null ? "" : status;
        this.historySize = historySize;
        this.historyJson = historyJson == null ? "" : historyJson;
    }

    /** Serialisiert den State als JSON (historyJson wird von JSONObject automatisch escaped). */
    public static String toJson(String task, String provider, long startedAt, String status,
                                int historySize, String historyJson) {
        try {
            return new JSONObject()
                    .put("task", task == null ? "" : task)
                    .put("provider", provider == null ? "" : provider)
                    .put("startedAt", startedAt)
                    .put("status", status == null ? "" : status)
                    .put("historySize", historySize)
                    .put("history", historyJson == null ? "" : historyJson)
                    .toString();
        } catch (JSONException e) {
            return "";
        }
    }

    /** Parst einen State-JSON-String; null bei kaputtem/leerem JSON. */
    public static AgentRunState parse(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(json);
            return new AgentRunState(
                    obj.optString("task", ""),
                    obj.optString("provider", ""),
                    obj.optLong("startedAt", 0L),
                    obj.optString("status", ""),
                    obj.optInt("historySize", 0),
                    obj.optString("history", ""));
        } catch (JSONException e) {
            return null;
        }
    }

    /** status == "running" (App-Kill während des Laufs → gilt beim nächsten Start als crashed). */
    public boolean isRunning() { return STATUS_RUNNING.equals(status); }

    /** status == "crashed". */
    public boolean isCrashed() { return STATUS_CRASHED.equals(status); }
}
