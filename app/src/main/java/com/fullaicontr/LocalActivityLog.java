package com.fullaicontr;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Private bounded event log; records fixed action labels only, never paths or file contents. */
final class LocalActivityLog {
    static final int MAX_ENTRIES = 200;
    private static final String PREFS = "local_activity_log";
    private static final String ENTRIES = "entries";
    private static final Object LOCK = new Object();

    enum Action {
        FILE_OPENED("Datei geöffnet"),
        FILE_SAVED("Datei gespeichert"),
        EXTERNAL_RELOAD("Externe Änderung neu geladen"),
        TAB_REORDERED("Editor-Tabs neu geordnet"),
        MULTI_EDIT("Gleichlautende Textstellen gemeinsam bearbeitet");

        final String label;
        Action(String label) { this.label = label; }
    }

    private LocalActivityLog() { }

    static void record(Context context, Action action) {
        if (context == null || action == null) throw new IllegalArgumentException("Log-Ereignis fehlt");
        synchronized (LOCK) {
            SharedPreferences preferences = preferences(context);
            List<String> entries = readRaw(preferences);
            entries.add(System.currentTimeMillis() + "|" + action.name());
            List<String> bounded = keepLast(entries, MAX_ENTRIES);
            if (!preferences.edit().putString(ENTRIES, new JSONArray(bounded).toString()).commit())
                throw new IllegalStateException("Aktivitätsprotokoll konnte nicht gespeichert werden");
        }
    }

    static List<String> read(Context context) {
        if (context == null) throw new IllegalArgumentException("Kontext fehlt");
        List<String> result = new ArrayList<>();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        for (String entry : readRaw(preferences(context))) {
            int separator = entry.indexOf('|');
            if (separator <= 0) continue;
            try {
                long timestamp = Long.parseLong(entry.substring(0, separator));
                Action action = Action.valueOf(entry.substring(separator + 1));
                result.add(format.format(new Date(timestamp)) + "  ·  " + action.label);
            } catch (IllegalArgumentException malformedEntry) {
                // Ignore individually malformed rows while retaining valid local history.
            }
        }
        return result;
    }

    static void clear(Context context) {
        if (context == null) throw new IllegalArgumentException("Kontext fehlt");
        if (!preferences(context).edit().remove(ENTRIES).commit())
            throw new IllegalStateException("Aktivitätsprotokoll konnte nicht geleert werden");
    }

    static List<String> keepLast(List<String> entries, int limit) {
        List<String> result = new ArrayList<>();
        if (entries == null || limit <= 0) return result;
        int start = Math.max(0, entries.size() - limit);
        for (int i = start; i < entries.size(); i++) {
            String entry = entries.get(i);
            if (entry != null) result.add(entry);
        }
        return result;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static List<String> readRaw(SharedPreferences preferences) {
        String encoded = preferences.getString(ENTRIES, "[]");
        List<String> result = new ArrayList<>();
        try {
            JSONArray entries = new JSONArray(encoded);
            for (int i = 0; i < entries.length(); i++) {
                String entry = entries.optString(i, "");
                if (!entry.isEmpty()) result.add(entry);
            }
        } catch (JSONException e) {
            throw new IllegalStateException("Aktivitätsprotokoll ist beschädigt", e);
        }
        return result;
    }
}
