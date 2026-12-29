package com.fullaicontr;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * GitHub-Integration (REST, kein JGit/natives git nötig): Login via Personal Access Token
 * (verschlüsselt in Prefs), Repo-Liste + Repo-Info + Commit-Log, Klonen als Projekt über
 * den zipball und Push über die Contents-API (PUT/DELETE pro Datei – jede Datei ein Commit).
 *
 * Aufbau wie ApiClient: die Netzwerk-Calls laufen on-device (nicht JVM-testbar), die
 * Parser/Body-Builder sind reine Statik und in GitHubApiParseTest abgesichert.
 * Sicherheit: Token niemals loggen; Kommunikation nur mit https://api.github.com.
 */
public class GitHubApi {

    public static final String API_BASE = "https://api.github.com";
    /** Push-Schutz: mehr Dateien pro Push nicht zulassen (UI bricht mit Meldung ab). */
    public static final int MAX_PUSH_FILES = 200;

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)   // PUT/zipball können länger dauern
            .build();

    // =====================================================================================
    // Ergebnis-Typ (ok=true + data=null ist KEIN Fehler, sondern "nicht gefunden" bei getFileSha)
    // =====================================================================================

    public static class GH<T> {
        public final T data;
        public final String error;
        private GH(T data, String error) { this.data = data; this.error = error; }
        public static <T> GH<T> ok(T data) { return new GH<>(data, null); }
        public static <T> GH<T> fail(String error) { return new GH<>(null, error); }
        public boolean isOk() { return error == null; }
    }

    // =====================================================================================
    // Datentypen (Parser-Ergebnisse)
    // =====================================================================================

    /** GET /user – Login-Identität für "Angemeldet als …". */
    public static class RepoUser {
        public final String login;
        public final String name;
        public RepoUser(String login, String name) { this.login = login; this.name = name; }
    }

    /** Repo-Karte (GET /user/repos, GET /repos/{o}/{r}). */
    public static class RepoInfo {
        public final String fullName;        // "owner/repo"
        public final String defaultBranch;   // "" wenn unbekannt
        public final String description;     // "" wenn null
        public final boolean privateRepo;
        public final int stargazers;
        public final String pushedAt;        // ISO 8601 oder ""
        public RepoInfo(String fullName, String defaultBranch, String description,
                        boolean privateRepo, int stargazers, String pushedAt) {
            this.fullName = fullName; this.defaultBranch = defaultBranch;
            this.description = description == null ? "" : description;
            this.privateRepo = privateRepo; this.stargazers = stargazers;
            this.pushedAt = pushedAt == null ? "" : pushedAt;
        }
    }

    /** Commit-Log-Eintrag (GET /repos/{o}/{r}/commits). */
    public static class CommitEntry {
        public final String sha;
        public final String message;
        public final String author;
        public final String date;            // ISO 8601 oder ""
        public CommitEntry(String sha, String message, String author, String date) {
            this.sha = sha; this.message = message; this.author = author; this.date = date;
        }
        /** Kurze SHA-Anzeige (GitHub-Stil: 7–8 Zeichen). */
        public String sha8() { return sha == null ? "" : sha.substring(0, Math.min(8, sha.length())); }
        /** Betreffzeile der Commit-Message (bis zum ersten Zeilenumbruch, getrimmt). */
        public String firstLine() {
            if (message == null) return "";
            int nl = message.indexOf('\n');
            return (nl < 0 ? message : message.substring(0, nl)).trim();
        }
    }

    // =====================================================================================
    // Parser (reine Statik – JVM-testbar)
    // =====================================================================================

    /** /user → RepoUser; null bei kaputtem JSON oder fehlendem login. */
    public static RepoUser parseUser(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(json);
            String login = o.optString("login", "");
            if (login.isEmpty()) return null;
            return new RepoUser(login, o.optString("name", ""));
        } catch (JSONException e) { return null; }
    }

    /** /user/repos → Liste (Fehler-tolerant: kaputte Einträge werden übersprungen). */
    public static List<RepoInfo> parseRepos(String json) {
        List<RepoInfo> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String full = o.optString("full_name", "");
                if (full.isEmpty() || !full.contains("/")) continue;
                String branch = o.optString("default_branch", "");
                out.add(new RepoInfo(full, branch == null ? "" : branch, o.optString("description", ""),
                        o.optBoolean("private", false), o.optInt("stargazers_count", 0),
                        o.optString("pushed_at", "")));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    /** /repos/{o}/{r}/commits → Liste; Author/Datum aus commit.author (nicht top-level author). */
    public static List<CommitEntry> parseCommits(String json) {
        List<CommitEntry> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                JSONObject commit = o.optJSONObject("commit");
                if (commit == null) continue;
                JSONObject author = commit.optJSONObject("author");
                out.add(new CommitEntry(o.optString("sha", ""),
                        commit.optString("message", ""),
                        author == null ? "" : author.optString("name", ""),
                        author == null ? "" : author.optString("date", "")));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    /** GET contents/{path} → blob-sha (für PUT-Update/DELETE); null bei fehlt/kaputt/leer. */
    public static String parseContentsSha(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            String sha = new JSONObject(json).optString("sha", "");
            return sha.isEmpty() ? null : sha;
        } catch (JSONException e) { return null; }
    }

    /** PUT-Body für Contents-API: message + Base64-Content + branch (+ sha bei Update). */
    public static JSONObject buildPutBody(String message, byte[] content, String sha, String branch)
            throws JSONException {
        JSONObject body = new JSONObject().put("message", message)
                .put("content", encodeContent(content == null ? new byte[0] : content))
                .put("branch", branch == null ? "" : branch);
        if (sha != null && !sha.trim().isEmpty()) body.put("sha", sha);
        return body;
    }

    /** Base64 ohne Zeilenumbrüche (GitHub akzeptiert standard, nicht MIME). */
    public static String encodeContent(byte[] content) {
        return java.util.Base64.getEncoder().encodeToString(content == null ? new byte[0] : content);
    }

    /** "owner/repo" → {owner, repo}; null bei ungültiger Form. */
    public static String[] splitOwnerRepo(String ownerRepo) {
        if (ownerRepo == null) return null;
        String s = ownerRepo.trim();
        String[] parts = s.split("/");
        if (parts.length != 2) return null;
        if (parts[0].trim().isEmpty() || parts[1].trim().isEmpty()) return null;
        return new String[]{parts[0].trim(), parts[1].trim()};
    }

    /** Root-Cause-Fehlermeldung (Stil friendlyHttpError) – 200 hier nur für Unit-Tests. */
    static String friendlyHttp(int code, String body) {
        String msg = extractMessage(body);
        switch (code) {
            case 401: return "Token ungültig oder abgelaufen";
            case 403: return "Zugriff verweigert (Token-Rechte? Rate-Limit?)" + suffix(msg);
            case 404: return "nicht gefunden (Repo/Pfad/Branch falsch?)" + suffix(msg);
            case 422: return "HTTP 422" + suffix(msg);
            case 429: return "Rate-Limit erreicht – später erneut versuchen";
            default:  return "HTTP " + code + suffix(msg);
        }
    }

    private static String suffix(String msg) { return msg == null ? "" : ": " + msg; }

    /** "message"-Feld aus einer GitHub-Fehler-Antwort (null wenn nicht lesbar). */
    static String extractMessage(String body) {
        if (body == null || body.trim().isEmpty()) return null;
        try {
            String m = new JSONObject(body).optString("message", "");
            return m.isEmpty() ? null : m;
        } catch (JSONException e) { return null; }
    }

    // =====================================================================================
    // Netzwerk (on-device; OkHttp synchron – Aufrufer ist ein Hintergrund-Thread)
    // =====================================================================================

    private static Request.Builder request(String url, String token) {
        return new Request.Builder().url(url)
                .header("Authorization", "Bearer " + (token == null ? "" : token))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "FullAiContr");
    }

    private static String readBody(Response r) throws IOException {
        return r.body() == null ? "" : r.body().string();
    }

    /** GET /user – Token verifizieren und Login liefern. */
    public static GH<RepoUser> verifyToken(String token) {
        try (Response r = CLIENT.newCall(request(API_BASE + "/user", token).build()).execute()) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            RepoUser u = parseUser(body);
            return u == null ? GH.fail("Antwort unvollständig (kein login)") : GH.ok(u);
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** GET /user/repos – eigene Repos, nach letztem Push sortiert, max. 100. */
    public static GH<List<RepoInfo>> listRepos(String token) {
        try (Response r = CLIENT.newCall(request(API_BASE + "/user/repos?sort=pushed&per_page=100", token)
                .build()).execute()) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            return GH.ok(parseRepos(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** GET /repos/{owner}/{repo} – Repo-Info (Default-Branch, Beschreibung …). */
    public static GH<RepoInfo> repoInfo(String token, String owner, String repo) {
        try (Response r = CLIENT.newCall(request(API_BASE + "/repos/" + owner + "/" + repo, token)
                .build()).execute()) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            List<RepoInfo> one = parseRepos("[" + body + "]");
            return one.isEmpty() ? GH.fail("Repo-Antwort unvollständig") : GH.ok(one.get(0));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** GET /repos/{owner}/{repo}/commits?sha={branch} – Commit-Log (limit Einträge). */
    public static GH<List<CommitEntry>> listCommits(String token, String owner, String repo,
                                                    String branch, int limit) {
        int per = Math.max(1, Math.min(100, limit));
        String url = API_BASE + "/repos/" + owner + "/" + repo
                + "/commits?per_page=" + per + (branch == null || branch.isEmpty() ? "" : "&sha=" + branch);
        try (Response r = CLIENT.newCall(request(url, token).build()).execute()) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            return GH.ok(parseCommits(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /**
     * GET /repos/{owner}/{repo}/zipball?ref={branch} – Repo als ZIP-Stream (GitHub-zipball
     * mit Root-Ordner). Der zurückgegebene Stream schließt im close() auch die Response –
     * der Aufrufer behandelt ihn wie jeden InputStream (try-with-resources).
     */
    public static InputStream openZipStream(String token, String owner, String repo, String branch)
            throws IOException {
        String url = API_BASE + "/repos/" + owner + "/" + repo + "/zipball"
                + (branch == null || branch.isEmpty() ? "" : "?ref=" + branch);
        Response r = CLIENT.newCall(request(url, token).build()).execute();
        if (!r.isSuccessful()) {
            String body = "";
            try { body = readBody(r); } catch (IOException ignored) { }
            r.close();
            throw new IOException(friendlyHttp(r.code(), body));
        }
        final Response resp = r;
        InputStream src = resp.body() == null ? null : resp.body().byteStream();
        if (src == null) { resp.close(); throw new IOException("Leere Antwort"); }
        return new java.io.FilterInputStream(src) {
            @Override public void close() throws IOException {
                try { super.close(); } finally { resp.close(); }
            }
        };
    }

    /**
     * GET /repos/{owner}/{repo}/contents/{path}?ref={branch} – remote blob-sha für
     * PUT-Update/DELETE. ok+null = Datei existiert remote nicht (neu anlegen);
     * fail = echter Fehler (401/403/Netzwerk …).
     */
    public static GH<String> getFileSha(String token, String owner, String repo, String branch, String path) {
        String url = API_BASE + "/repos/" + owner + "/" + repo + "/contents/" + encodePath(path)
                + "?ref=" + (branch == null ? "" : branch);
        try (Response r = CLIENT.newCall(request(url, token).build()).execute()) {
            String body = readBody(r);
            if (r.code() == 404) return GH.ok(null);   // nicht vorhanden → neu anlegen
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            return GH.ok(parseContentsSha(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** PUT contents – Datei anlegen (sha=null) bzw. updaten (sha=remote blob-sha). Liefert Commit-sha. */
    public static GH<String> putFile(String token, String owner, String repo, String branch,
                                     String path, String message, byte[] content, String sha) {
        try {
            JSONObject body = buildPutBody(message, content, sha, branch);
            Request req = request(API_BASE + "/repos/" + owner + "/" + repo + "/contents/" + encodePath(path), token)
                    .put(RequestBody.create(MediaType.parse("application/json"), body.toString()))
                    .build();
            try (Response r = CLIENT.newCall(req).execute()) {
                String respBody = readBody(r);
                if (r.code() != 200 && r.code() != 201)
                    return GH.fail(friendlyHttp(r.code(), respBody));
                try {
                    JSONObject commit = new JSONObject(respBody).optJSONObject("commit");
                    return GH.ok(commit == null ? "" : commit.optString("sha", ""));
                } catch (JSONException e) {
                    return GH.ok("");
                }
            } catch (IOException e) {
                return GH.fail("Netzwerkfehler: " + e.getMessage());
            }
        } catch (JSONException e) {
            return GH.fail("Interner Fehler (Body-Bau): " + e.getMessage());
        }
    }

    /** DELETE contents – Datei löschen (braucht remote blob-sha). */
    public static GH<String> deleteFile(String token, String owner, String repo, String branch,
                                        String path, String message, String sha) {
        if (sha == null || sha.isEmpty()) return GH.fail("Kein remote sha für Löschen von " + path);
        try {
            JSONObject body = new JSONObject().put("message", message).put("sha", sha)
                    .put("branch", branch == null ? "" : branch);
            Request req = request(API_BASE + "/repos/" + owner + "/" + repo + "/contents/" + encodePath(path), token)
                    .delete(RequestBody.create(MediaType.parse("application/json"), body.toString()))
                    .build();
            try (Response r = CLIENT.newCall(req).execute()) {
                String respBody = readBody(r);
                if (r.code() != 200) return GH.fail(friendlyHttp(r.code(), respBody));
                return GH.ok("");
            } catch (IOException e) {
                return GH.fail("Netzwerkfehler: " + e.getMessage());
            }
        } catch (JSONException e) {
            return GH.fail("Interner Fehler (Body-Bau): " + e.getMessage());
        }
    }

    /** Pfad-Segmente URL-safe encodieren (Slashes bleiben erhalten). */
    static String encodePath(String path) {
        if (path == null || path.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String seg : path.split("/", -1)) {
            if (sb.length() > 0) sb.append('/');
            sb.append(android.net.Uri.encode(seg));
        }
        return sb.toString();
    }
}
