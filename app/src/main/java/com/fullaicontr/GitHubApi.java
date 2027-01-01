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
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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

    /** Push-Schutz: max. Größe pro Datei (Contents/Blob-Limit der App, nicht von GitHub). */
    public static final long MAX_FILE_BYTES = 10L * 1024 * 1024;

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)   // PUT/zipball können länger dauern
            .retryOnConnectionFailure(true)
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
        public final List<String> parents;
        public CommitEntry(String sha, String message, String author, String date) {
            this(sha, message, author, date, new ArrayList<>());
        }
        public CommitEntry(String sha, String message, String author, String date, List<String> parents) {
            this.sha = sha; this.message = message; this.author = author; this.date = date;
            this.parents = parents == null ? new ArrayList<>() : new ArrayList<>(parents);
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

    public static class BlameRange {
        public final int startingLine, endingLine, age;
        public final String sha, message, author, date;
        BlameRange(int startingLine, int endingLine, int age, String sha,
                   String message, String author, String date) {
            this.startingLine = startingLine;
            this.endingLine = endingLine;
            this.age = age;
            this.sha = sha == null ? "" : sha;
            this.message = message == null ? "" : message;
            this.author = author == null ? "" : author;
            this.date = date == null ? "" : date;
        }
    }

    public static class BlameResult {
        public final List<BlameRange> ranges;
        public final boolean truncated;
        BlameResult(List<BlameRange> ranges, boolean truncated) {
            this.ranges = ranges;
            this.truncated = truncated;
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
                List<String> parents = new ArrayList<>();
                JSONArray parentArray = o.optJSONArray("parents");
                if (parentArray != null) {
                    for (int p = 0; p < parentArray.length(); p++) {
                        JSONObject parent = parentArray.optJSONObject(p);
                        String parentSha = parent == null ? "" : parent.optString("sha", "");
                        if (!parentSha.isEmpty()) parents.add(parentSha);
                    }
                }
                out.add(new CommitEntry(o.optString("sha", ""),
                        commit.optString("message", ""),
                        author == null ? "" : author.optString("name", ""),
                        author == null ? "" : author.optString("date", ""), parents));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    public static List<WorkflowRun> parseWorkflowRuns(String json) {
        List<WorkflowRun> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(json);
            JSONArray runs = root.optJSONArray("workflow_runs");
            if (runs == null) return out;
            for (int i = 0; i < runs.length(); i++) {
                JSONObject run = runs.optJSONObject(i);
                if (run == null) continue;
                out.add(new WorkflowRun(run.optLong("id", 0),
                        run.optString("name", ""),
                        run.optString("status", ""),
                        run.optString("conclusion", ""),
                        run.optString("head_branch", ""),
                        run.optString("head_sha", ""),
                        run.optString("html_url", ""),
                        run.optString("created_at", "")));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    public static List<PullRequestEntry> parsePullRequests(String json) {
        List<PullRequestEntry> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject pr = array.optJSONObject(i);
                if (pr == null) continue;
                JSONObject head = pr.optJSONObject("head");
                JSONObject base = pr.optJSONObject("base");
                JSONObject user = pr.optJSONObject("user");
                out.add(new PullRequestEntry(pr.optInt("number", 0),
                        pr.optString("title", ""), pr.optString("state", ""),
                        head == null ? "" : head.optString("ref", ""),
                        base == null ? "" : base.optString("ref", ""),
                        pr.optString("html_url", ""),
                        user == null ? "" : user.optString("login", "")));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    public static BlameResult parseBlame(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(json);
            JSONArray errors = root.optJSONArray("errors");
            if (errors != null && errors.length() > 0) return null;
            JSONObject data = root.optJSONObject("data");
            JSONObject repository = data == null ? null : data.optJSONObject("repository");
            JSONObject object = repository == null ? null : repository.optJSONObject("object");
            JSONObject blame = object == null ? null : object.optJSONObject("blame");
            JSONArray ranges = blame == null ? null : blame.optJSONArray("ranges");
            List<BlameRange> out = new ArrayList<>();
            if (ranges == null) return new BlameResult(out, false);
            int cap = 100;
            for (int i = 0; i < ranges.length() && i < cap; i++) {
                JSONObject range = ranges.optJSONObject(i);
                JSONObject commit = range == null ? null : range.optJSONObject("commit");
                if (range == null || commit == null) continue;
                JSONObject author = commit.optJSONObject("author");
                out.add(new BlameRange(range.optInt("startingLine", 0),
                        range.optInt("endingLine", 0), range.optInt("age", 0),
                        commit.optString("oid", ""), commit.optString("messageHeadline", ""),
                        author == null ? "" : author.optString("name", ""),
                        commit.optString("committedDate", "")));
            }
            return new BlameResult(out, ranges.length() > cap);
        } catch (JSONException e) {
            return null;
        }
    }

    /** /repos/{o}/{r}/commits/{sha} → CommitDetail; null bei kaputtem JSON oder fehlender sha. */
    public static CommitDetail parseCommitDetail(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(json);
            String sha = o.optString("sha", "");
            if (sha.isEmpty()) return null;
            JSONObject commit = o.optJSONObject("commit");
            String message = "", author = "", date = "";
            if (commit != null) {
                message = commit.optString("message", "");
                JSONObject a = commit.optJSONObject("author");
                if (a != null) { author = a.optString("name", ""); date = a.optString("date", ""); }
            }
            List<FileStat> files = new ArrayList<>();
            JSONArray fa = o.optJSONArray("files");
            if (fa != null) {
                for (int i = 0; i < fa.length(); i++) {
                    JSONObject f = fa.optJSONObject(i);
                    if (f == null) continue;
                    String fn = f.optString("filename", "");
                    if (fn.isEmpty()) continue;
                    files.add(new FileStat(fn, f.optString("status", ""),
                            f.optInt("additions", 0), f.optInt("deletions", 0),
                            f.optInt("changes", 0), f.optString("patch", "")));
                }
            }
            JSONObject stats = o.optJSONObject("stats");
            int ta = stats == null ? 0 : stats.optInt("additions", 0);
            int td = stats == null ? 0 : stats.optInt("deletions", 0);
            return new CommitDetail(sha, message, author, date, files, ta, td);
        } catch (JSONException e) {
            return null;
        }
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

    private static Response executeGetWithReconnect(Request request) throws IOException {
        if (!"GET".equals(request.method()))
            throw new IllegalArgumentException("Reconnect-Wiederholung ist nur für GET erlaubt");
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Response response = CLIENT.newCall(request).execute();
                if (attempt == 0 && isRetryableReadStatus(response.code())) {
                    response.close();
                    waitBeforeReadRetry();
                    continue;
                }
                return response;
            } catch (IOException e) {
                if (attempt != 0 || Thread.currentThread().isInterrupted()) throw e;
                waitBeforeReadRetry();
            }
        }
        throw new IOException("GET-Wiederholung ausgeschöpft");
    }

    static boolean isRetryableReadStatus(int statusCode) {
        return statusCode == 500 || statusCode == 502 || statusCode == 503 || statusCode == 504;
    }

    private static void waitBeforeReadRetry() throws IOException {
        try {
            Thread.sleep(350);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException("Wiederholung durch Abbruch unterbrochen");
        }
    }

    /** GET /user – Token verifizieren und Login liefern. */
    public static GH<RepoUser> verifyToken(String token) {
        try (Response r = executeGetWithReconnect(request(API_BASE + "/user", token).build())) {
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
        try (Response r = executeGetWithReconnect(
                request(API_BASE + "/user/repos?sort=pushed&per_page=100", token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            return GH.ok(parseRepos(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** GET /repos/{owner}/{repo} – Repo-Info (Default-Branch, Beschreibung …). */
    public static GH<RepoInfo> repoInfo(String token, String owner, String repo) {
        try (Response r = executeGetWithReconnect(
                request(API_BASE + "/repos/" + owner + "/" + repo, token).build())) {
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
                + "/commits?per_page=" + per + (branch == null || branch.isEmpty() ? "" : "&sha=" + encodeQuery(branch));
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            return GH.ok(parseCommits(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    public static GH<List<WorkflowRun>> listWorkflowRuns(String token, String owner, String repo,
                                                         int limit) {
        int per = Math.max(1, Math.min(100, limit));
        String url = API_BASE + "/repos/" + owner + "/" + repo
                + "/actions/runs?per_page=" + per;
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            return GH.ok(parseWorkflowRuns(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    public static GH<List<PullRequestEntry>> listPullRequests(String token, String owner,
                                                              String repo, int limit) {
        int per = Math.max(1, Math.min(100, limit));
        String url = API_BASE + "/repos/" + owner + "/" + repo
                + "/pulls?state=open&per_page=" + per;
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            return GH.ok(parsePullRequests(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** GET commits filtered to an exact repository path; all query values are URL-encoded. */
    public static GH<List<CommitEntry>> listFileCommits(String token, String owner, String repo,
                                                        String branch, String path, int limit) {
        if (path == null || path.trim().isEmpty()) return GH.fail("Dateipfad fehlt");
        String normalizedPath = path.trim();
        if (normalizedPath.length() > 4096) return GH.fail("Dateipfad ist zu lang");
        int per = Math.max(1, Math.min(100, limit));
        String url = fileCommitsUrl(owner, repo, branch, normalizedPath, per);
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            return GH.ok(parseCommits(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** GraphQL blame lookup for a path at an exact ref; read-only POST is never retried. */
    public static GH<BlameResult> fileBlame(String token, String owner, String repo,
                                            String branch, String path) {
        if (path == null || path.trim().isEmpty()) return GH.fail("Dateipfad fehlt");
        String normalizedPath = path.trim();
        if (normalizedPath.length() > 4096) return GH.fail("Dateipfad ist zu lang");
        try {
            JSONObject variables = new JSONObject()
                    .put("owner", owner)
                    .put("name", repo)
                    .put("expression", (branch == null || branch.isEmpty() ? "HEAD" : branch)
                            + ":" + normalizedPath);
            JSONObject body = new JSONObject()
                    .put("query", "query($owner:String!,$name:String!,$expression:String!){"
                            + "repository(owner:$owner,name:$name){"
                            + "object(expression:$expression){... on Blob{blame{ranges{startingLine "
                            + "endingLine age commit{oid messageHeadline committedDate author{name}}}}}}}}")
                    .put("variables", variables);
            Request req = request(API_BASE + "/graphql", token)
                    .post(RequestBody.create(MediaType.parse("application/json"), body.toString()))
                    .build();
            try (Response response = CLIENT.newCall(req).execute()) {
                String responseBody = readBody(response);
                if (!response.isSuccessful()) return GH.fail(friendlyHttp(response.code(), responseBody));
                BlameResult result = parseBlame(responseBody);
                return result == null ? GH.fail("Blame-Antwort ungültig oder GraphQL-Fehler")
                        : GH.ok(result);
            }
        } catch (JSONException e) {
            return GH.fail("Blame-Anfrage konnte nicht erstellt werden: " + e.getMessage());
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    static String fileCommitsUrl(String owner, String repo, String branch, String path, int limit) {
        int per = Math.max(1, Math.min(100, limit));
        return API_BASE + "/repos/" + owner + "/" + repo + "/commits?per_page=" + per
                + (branch == null || branch.isEmpty() ? "" : "&sha=" + encodeQuery(branch))
                + "&path=" + encodeQuery(path == null ? "" : path);
    }

    private static String encodeQuery(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException("UTF-8 ist nicht verfügbar", e);
        }
    }

    /** Datei-Statistik eines Commits (REST commits-Endpoint): +/-, Status, Patch-Ausschnitt. */
    public static class FileStat {
        public final String filename, status, patch;
        public final int additions, deletions, changes;
        FileStat(String filename, String status, int additions, int deletions, int changes, String patch) {
            this.filename = filename; this.status = status == null ? "" : status;
            this.additions = additions; this.deletions = deletions; this.changes = changes;
            this.patch = patch == null ? "" : patch;
        }
        /** +adds/-dels kurz (GitHub-Stil: +123 −45). */
        public String plusMinus() {
            return "+" + additions + " −" + deletions;
        }
        /** Status-Icon (rein, testbar): ✚ added, 🗑 removed, ➜ renamed, ✎ modified, sonst •. */
        public String statusIcon() {
            if ("added".equals(status)) return "✚";
            if ("removed".equals(status)) return "🗑";
            if ("renamed".equals(status)) return "➜";
            if ("modified".equals(status)) return "✎";
            return "•";
        }
    }

    /** Commit-Details (GET /commits/{sha}): Kopf-Daten + Datei-Liste + Gesamt-Statistik. */
    public static class CommitDetail {
        public final String sha, message, author, date;
        public final List<FileStat> files;
        public final int totalAdditions, totalDeletions;
        CommitDetail(String sha, String message, String author, String date,
                     List<FileStat> files, int totalAdditions, int totalDeletions) {
            this.sha = sha; this.message = message; this.author = author; this.date = date;
            this.files = files; this.totalAdditions = totalAdditions; this.totalDeletions = totalDeletions;
        }
        public String sha8() { return sha == null ? "" : sha.substring(0, Math.min(8, sha.length())); }
        public String firstLine() {
            if (message == null) return "";
            int nl = message.indexOf('\n');
            return (nl < 0 ? message : message.substring(0, nl)).trim();
        }
    }

    public static class WorkflowRun {
        public final long id;
        public final String name, status, conclusion, branch, sha, url, createdAt;
        WorkflowRun(long id, String name, String status, String conclusion,
                    String branch, String sha, String url, String createdAt) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.status = status == null ? "" : status;
            this.conclusion = conclusion == null ? "" : conclusion;
            this.branch = branch == null ? "" : branch;
            this.sha = sha == null ? "" : sha;
            this.url = url == null ? "" : url;
            this.createdAt = createdAt == null ? "" : createdAt;
        }
    }

    public static class PullRequestEntry {
        public final int number;
        public final String title, state, head, base, url, user;
        PullRequestEntry(int number, String title, String state, String head,
                         String base, String url, String user) {
            this.number = number;
            this.title = title == null ? "" : title;
            this.state = state == null ? "" : state;
            this.head = head == null ? "" : head;
            this.base = base == null ? "" : base;
            this.url = url == null ? "" : url;
            this.user = user == null ? "" : user;
        }
    }

    /**
     * GET /repos/{owner}/{repo}/commits/{sha} – Commit-Details inkl. Datei-Statistik und
     * Patch-Ausschnitten (nur REST-Endpoint, nicht Git-Data-API – der liefert keine Diffs).
     */
    public static GH<CommitDetail> commitDetail(String token, String owner, String repo, String sha) {
        String url = API_BASE + "/repos/" + owner + "/" + repo + "/commits/" + sha;
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            CommitDetail d = parseCommitDetail(body);
            return d == null ? GH.fail("Unerwartete Commit-Antwort") : GH.ok(d);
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
        Response r = executeGetWithReconnect(request(url, token).build());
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
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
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

    // =====================================================================================
    // Git-Data-API (v2): EIN Commit pro Push – Ref → Tree → Blobs → Tree → Commit → Ref
    // =====================================================================================

    /** GET /repos/{o}/{r}/git/ref/heads/{branch} → HEAD-Commit-sha. */
    public static GH<String> getHeadSha(String token, String owner, String repo, String branch) {
        String url = API_BASE + "/repos/" + owner + "/" + repo + "/git/ref/heads/" + branch;
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            String sha = parseRefSha(body);
            return sha == null ? GH.fail("Branch-Antwort unvollständig") : GH.ok(sha);
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    // =====================================================================================
    // Branch-Verwaltung (K12 #3: Experiment-Branches)
    // =====================================================================================

    /** GET /repos/{o}/{r}/branches – Branch-Namen für den Wechsel-Dialog (max. 100). */
    public static GH<List<String>> listBranches(String token, String owner, String repo) {
        String url = API_BASE + "/repos/" + owner + "/" + repo + "/branches?per_page=100";
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            return GH.ok(parseBranchNames(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** branches-Antwort → Liste der Namen (Fehler-tolerant, Einträge ohne Name übersprungen). */
    static List<String> parseBranchNames(String json) {
        List<String> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String name = o.optString("name", "");
                if (!name.isEmpty()) out.add(name);
            }
        } catch (JSONException ignored) { }
        return out;
    }

    /** GET /repos/{o}/{r}/git/commits/{sha} → tree-sha dieses Commits. */
    public static GH<String> getTreeShaOfCommit(String token, String owner, String repo, String commitSha) {
        String url = API_BASE + "/repos/" + owner + "/" + repo + "/git/commits/" + commitSha;
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            String sha = parseCommitTreeSha(body);
            return sha == null ? GH.fail("Commit-Antwort unvollständig") : GH.ok(sha);
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** GET /repos/{o}/{r}/git/trees/{sha}?recursive=1 → Map relPath→blob-sha (nur blobs).
     *  fail bei truncated (zu großer Tree). */
    public static GH<Map<String, String>> getTree(String token, String owner, String repo, String treeSha) {
        String url = API_BASE + "/repos/" + owner + "/" + repo + "/git/trees/" + treeSha + "?recursive=1";
        try (Response r = executeGetWithReconnect(request(url, token).build())) {
            String body = readBody(r);
            if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
            if (isTreeTruncated(body))
                return GH.fail("Repo-Tree zu groß (truncated) – Push via App nicht unterstützt");
            return GH.ok(parseTree(body));
        } catch (IOException e) {
            return GH.fail("Netzwerkfehler: " + e.getMessage());
        }
    }

    /** POST /repos/{o}/{r}/git/blobs → blob-sha für den neuen Tree-Eintrag. */
    public static GH<String> createBlob(String token, String owner, String repo, byte[] content) {
        try {
            Request req = request(API_BASE + "/repos/" + owner + "/" + repo + "/git/blobs", token)
                    .post(RequestBody.create(MediaType.parse("application/json"),
                            buildBlobBody(content).toString()))
                    .build();
            try (Response r = CLIENT.newCall(req).execute()) {
                String body = readBody(r);
                if (r.code() != 201 && r.code() != 200) return GH.fail(friendlyHttp(r.code(), body));
                String sha = parseBlobSha(body);
                return sha == null ? GH.fail("Blob-Antwort unvollständig") : GH.ok(sha);
            }
        } catch (IOException | JSONException e) {
            return GH.fail("Blob-Fehler: " + e.getMessage());
        }
    }

    /** POST /repos/{o}/{r}/git/trees – neuer Tree auf Basis von baseTree mit Änderungen [path, sha|null]. */
    public static GH<String> createTree(String token, String owner, String repo,
                                        String baseTreeSha, List<String[]> entries) {
        try {
            Request req = request(API_BASE + "/repos/" + owner + "/" + repo + "/git/trees", token)
                    .post(RequestBody.create(MediaType.parse("application/json"),
                            buildTreeBody(baseTreeSha, entries).toString()))
                    .build();
            try (Response r = CLIENT.newCall(req).execute()) {
                String body = readBody(r);
                if (r.code() != 201 && r.code() != 200) return GH.fail(friendlyHttp(r.code(), body));
                String sha = parseRefSha(body);   // Tree-Antwort hat sha direkt (kein object-Wrapper)
                return sha == null ? GH.fail("Tree-Antwort unvollständig") : GH.ok(sha);
            }
        } catch (IOException | JSONException e) {
            return GH.fail("Tree-Fehler: " + e.getMessage());
        }
    }

    /** POST /repos/{o}/{r}/git/commits – neuer Commit (parentSha null = Initial-Commit). */
    public static GH<String> createCommit(String token, String owner, String repo,
                                          String message, String treeSha, String parentSha) {
        try {
            Request req = request(API_BASE + "/repos/" + owner + "/" + repo + "/git/commits", token)
                    .post(RequestBody.create(MediaType.parse("application/json"),
                            buildCommitBody(message, treeSha, parentSha).toString()))
                    .build();
            try (Response r = CLIENT.newCall(req).execute()) {
                String body = readBody(r);
                if (r.code() != 201 && r.code() != 200) return GH.fail(friendlyHttp(r.code(), body));
                String sha = parseRefSha(body);
                return sha == null ? GH.fail("Commit-Antwort unvollständig") : GH.ok(sha);
            }
        } catch (IOException | JSONException e) {
            return GH.fail("Commit-Fehler: " + e.getMessage());
        }
    }

    /** PATCH /repos/{o}/{r}/git/refs/heads/{branch} – Branch auf neuen Commit bewegen (fast-forward). */
    public static GH<String> updateRef(String token, String owner, String repo, String branch, String commitSha) {
        try {
            Request req = request(API_BASE + "/repos/" + owner + "/" + repo + "/git/refs/heads/" + branch, token)
                    .patch(RequestBody.create(MediaType.parse("application/json"),
                            buildRefBody(commitSha).toString()))
                    .build();
            try (Response r = CLIENT.newCall(req).execute()) {
                String body = readBody(r);
                if (!r.isSuccessful()) return GH.fail(friendlyHttp(r.code(), body));
                return GH.ok(commitSha);
            }
        } catch (IOException | JSONException e) {
            return GH.fail("Ref-Fehler: " + e.getMessage());
        }
    }

    /** POST /repos/{o}/{r}/git/refs – Branch NEU anlegen (leeres Repo, Initial-Commit). */
    public static GH<String> createRef(String token, String owner, String repo, String branch, String commitSha) {
        try {
            Request req = request(API_BASE + "/repos/" + owner + "/" + repo + "/git/refs", token)
                    .post(RequestBody.create(MediaType.parse("application/json"),
                            buildCreateRefBody(branch, commitSha).toString()))
                    .build();
            try (Response r = CLIENT.newCall(req).execute()) {
                String body = readBody(r);
                if (r.code() != 201 && r.code() != 200) return GH.fail(friendlyHttp(r.code(), body));
                return GH.ok(commitSha);
            }
        } catch (IOException | JSONException e) {
            return GH.fail("Ref-Fehler: " + e.getMessage());
        }
    }

    // =====================================================================================
    // Git-Data-Parser (reine Statik – JVM-testbar)
    // =====================================================================================

    /** ref-Antwort → object.sha; null bei kaputt. */
    static String parseRefSha(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            String sha = new JSONObject(json).getJSONObject("object").optString("sha", "");
            return sha.isEmpty() ? null : sha;
        } catch (JSONException e) { return null; }
    }

    /** commit-Antwort → tree.sha; null bei kaputt. */
    static String parseCommitTreeSha(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            String sha = new JSONObject(json).getJSONObject("tree").optString("sha", "");
            return sha.isEmpty() ? null : sha;
        } catch (JSONException e) { return null; }
    }

    /** tree-Antwort (recursive) → Map path→blob-sha; NUR type=="blob" (Verzeichnisse raus). */
    static Map<String, String> parseTree(String json) {
        Map<String, String> out = new TreeMap<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray tree = new JSONObject(json).optJSONArray("tree");
            if (tree == null) return out;
            for (int i = 0; i < tree.length(); i++) {
                JSONObject e = tree.optJSONObject(i);
                if (e == null) continue;
                if (!"blob".equals(e.optString("type"))) continue;
                String path = e.optString("path", "");
                String sha = e.optString("sha", "");
                if (!path.isEmpty() && !sha.isEmpty()) out.put(path, sha);
            }
        } catch (JSONException ignored) { }
        return out;
    }

    /** tree-Antwort truncated? (fehlt = false). */
    static boolean isTreeTruncated(String json) {
        if (json == null || json.trim().isEmpty()) return false;
        try {
            return new JSONObject(json).optBoolean("truncated", false);
        } catch (JSONException e) { return false; }
    }

    /** POST blobs-Antwort → sha; null bei kaputt. */
    static String parseBlobSha(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            String sha = new JSONObject(json).optString("sha", "");
            return sha.isEmpty() ? null : sha;
        } catch (JSONException e) { return null; }
    }

    /** POST blobs-Body: Base64 + encoding. */
    static JSONObject buildBlobBody(byte[] content) throws JSONException {
        return new JSONObject().put("content", encodeContent(content))
                .put("encoding", "base64");
    }

    /** POST trees-Body: base_tree + Änderungen [path, blobSha|null] (null = Pfad löschen). */
    static JSONObject buildTreeBody(String baseTreeSha, List<String[]> entries) throws JSONException {
        JSONObject body = new JSONObject();
        if (baseTreeSha != null && !baseTreeSha.isEmpty()) body.put("base_tree", baseTreeSha);
        JSONArray tree = new JSONArray();
        for (String[] e : entries) {
            JSONObject o = new JSONObject().put("path", e[0])
                    .put("mode", "100644")
                    .put("type", "blob");
            if (e[1] == null) o.put("sha", JSONObject.NULL);   // Löschen
            else o.put("sha", e[1]);
            tree.put(o);
        }
        return body.put("tree", tree);
    }

    /** POST commits-Body: message + tree + parents (parentSha null = Initial-Commit ohne parents). */
    static JSONObject buildCommitBody(String message, String treeSha, String parentSha) throws JSONException {
        JSONObject body = new JSONObject().put("message", message == null ? "" : message)
                .put("tree", treeSha);
        JSONArray parents = new JSONArray();
        if (parentSha != null && !parentSha.isEmpty()) parents.put(parentSha);
        return body.put("parents", parents);
    }

    /** PATCH refs-Body: Branch auf sha bewegen. */
    static JSONObject buildRefBody(String commitSha) throws JSONException {
        return new JSONObject().put("sha", commitSha);
    }

    /** POST refs-Body: Branch NEU anlegen (leeres Repo). */
    static JSONObject buildCreateRefBody(String branch, String commitSha) throws JSONException {
        return new JSONObject().put("ref", "refs/heads/" + branch).put("sha", commitSha);
    }

    /**
     * Lokaler git-blob-SHA (SHA-1 über "blob <len>\0<content>", hex – exakt wie
     * git hash-object). Damit entscheidet der Push-Diff ohne API-Call, ob eine Datei
     * remote schon identisch ist.
     */
    static String gitBlobSha(byte[] content) {
        byte[] data = content == null ? new byte[0] : content;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            md.update(("blob " + data.length + "\0").getBytes(StandardCharsets.UTF_8));
            md.update(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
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
