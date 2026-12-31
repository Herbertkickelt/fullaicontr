package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Pure JSON profile helpers plus Prefs-backed named project configurations. */
public final class ProjectProfileManager {
    public static final String STORE_KEY = "workspace_project_profiles_v1";

    public static final class Profile {
        public final String name;
        public final String project;
        public final String runCommand;
        Profile(String name, String project, String runCommand) {
            this.name = name == null ? "" : name;
            this.project = project == null ? "" : project;
            this.runCommand = runCommand == null ? "" : runCommand;
        }
    }

    private ProjectProfileManager() { }

    public static String save(String existingJson, String name, String project, String runCommand)
            throws IllegalArgumentException {
        String normalized = normalizeName(name);
        if (normalized.isEmpty()) throw new IllegalArgumentException("Profilname darf nicht leer sein");
        JSONArray profiles = readArray(existingJson);
        JSONObject replacement = new JSONObject();
        try {
            replacement.put("name", normalized);
            replacement.put("project", project == null ? "" : project);
            replacement.put("runCommand", runCommand == null ? "" : runCommand);
        } catch (JSONException e) {
            throw new IllegalArgumentException("Profil konnte nicht erzeugt werden", e);
        }
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject item = profiles.optJSONObject(i);
            if (item != null && normalized.equals(item.optString("name"))) {
                JSONArray replaced = new JSONArray();
                for (int j = 0; j < profiles.length(); j++) {
                    if (j == i) replaced.put(replacement);
                    else replaced.put(profiles.opt(j));
                }
                return replaced.toString();
            }
        }
        profiles.put(replacement);
        return profiles.toString();
    }

    public static List<String> names(String json) {
        JSONArray profiles = readArray(json);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject item = profiles.optJSONObject(i);
            if (item != null) {
                String name = normalizeName(item.optString("name"));
                if (!name.isEmpty()) names.add(name);
            }
        }
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    public static Profile load(String json, String name) {
        JSONArray profiles = readArray(json);
        String normalized = normalizeName(name);
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject item = profiles.optJSONObject(i);
            if (item != null && normalized.equals(normalizeName(item.optString("name")))) {
                return new Profile(normalized, item.optString("project"),
                        item.optString("runCommand"));
            }
        }
        return null;
    }

    public static String remove(String existingJson, String name) {
        JSONArray profiles = readArray(existingJson);
        JSONArray remaining = new JSONArray();
        String normalized = normalizeName(name);
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject item = profiles.optJSONObject(i);
            if (item == null || normalized.equals(normalizeName(item.optString("name")))) continue;
            remaining.put(item);
        }
        return remaining.toString();
    }

    public static String normalizeName(String name) {
        if (name == null) return "";
        String normalized = name.trim();
        if (normalized.length() > 64) normalized = normalized.substring(0, 64);
        return normalized;
    }

    private static JSONArray readArray(String json) {
        if (json == null || json.trim().isEmpty()) return new JSONArray();
        try {
            return new JSONArray(json);
        } catch (JSONException e) {
            return new JSONArray();
        }
    }
}
