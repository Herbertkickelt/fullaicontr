package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Small app-local test runner history with bounded entries and no command output secrets. */
public final class TestRunHistory {
    public static final int MAX_ENTRIES = 10;

    public static final class Entry {
        public final String filter;
        public final boolean successful;
        public final long timestamp;
        public final int total;
        public final int failed;
        Entry(String filter, boolean successful, long timestamp, int total, int failed) {
            this.filter = filter == null ? "" : filter;
            this.successful = successful;
            this.timestamp = timestamp;
            this.total = total;
            this.failed = failed;
        }
    }

    private TestRunHistory() { }

    public static String record(String existingJson, String filter, boolean successful,
                                long timestamp, int total, int failed) throws JSONException {
        List<Entry> entries = parse(existingJson);
        entries.add(0, new Entry(filter == null ? "" : filter.trim(), successful, timestamp,
                Math.max(0, total), Math.max(0, failed)));
        while (entries.size() > MAX_ENTRIES) entries.remove(entries.size() - 1);
        JSONArray array = new JSONArray();
        for (Entry entry : entries) {
            array.put(new JSONObject()
                    .put("filter", entry.filter)
                    .put("successful", entry.successful)
                    .put("timestamp", entry.timestamp)
                    .put("total", entry.total)
                    .put("failed", entry.failed));
        }
        return array.toString();
    }

    public static List<Entry> parse(String json) throws JSONException {
        if (json == null || json.trim().isEmpty()) return new ArrayList<>();
        JSONArray array = new JSONArray(json);
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < array.length() && entries.size() < MAX_ENTRIES; i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String filter = item.optString("filter", "");
            if (filter.length() > 160) continue;
            entries.add(new Entry(filter, item.optBoolean("successful", false),
                    item.optLong("timestamp", 0), item.optInt("total", 0),
                    item.optInt("failed", 0)));
        }
        return entries;
    }

    public static Entry latest(String json) throws JSONException {
        List<Entry> entries = parse(json);
        return entries.isEmpty() ? null : entries.get(0);
    }

    public static List<Entry> entries(String json) {
        try {
            return Collections.unmodifiableList(parse(json));
        } catch (JSONException e) {
            return Collections.emptyList();
        }
    }
}
