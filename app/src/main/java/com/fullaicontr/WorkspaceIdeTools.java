package com.fullaicontr;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringReader;
import java.io.StringWriter;
import org.xml.sax.InputSource;

/** Bounded, local-only project indexing helpers for the coding workbench. */
public final class WorkspaceIdeTools {
    private static final int MAX_FILES = 4000;
    private static final long MAX_FILE_BYTES = 512 * 1024;
    private static final Pattern SYMBOL = Pattern.compile(
            "(?m)^\\s*(?:(?:public|private|protected|static|final|abstract|async|export|def|func|fn|class|interface|enum|struct|fun|function)\\s+)*(?:[\\w.$<>\\[\\]?]+\\s+)?([A-Za-z_$][\\w$]*)\\s*(?:\\(|\\{|:)");
    private static final Pattern SECRET = Pattern.compile(
            "(?i)(?:api[_-]?key|access[_-]?token|secret|password)\\s*[:=]\\s*['\"]?([A-Za-z0-9_./+=-]{8,})");
    private static final Pattern REQUIREMENT = Pattern.compile(
            "^\\s*([A-Za-z0-9_.-]+)(?:\\[[^]]+])?\\s*(?:(===|==|~=|!=|>=|<=|>|<)\\s*([^;\\s]+))?");
    private static final Pattern GRADLE_DEPENDENCY = Pattern.compile(
            "^\\s*(implementation|api|compileOnly|runtimeOnly|testImplementation|"
                    + "testRuntimeOnly|androidTestImplementation)\\s*\\(?\\s*['\"]([^'\"]+)['\"]");
    private static final List<String> EXCLUDED_DIRS = Arrays.asList(
            ".git", ".gradle", ".idea", "build", "node_modules", ".venv", "venv");

    private WorkspaceIdeTools() { }

    public static final class Match {
        public final String path;
        public final int line;
        public final String text;
        Match(String path, int line, String text) {
            this.path = path; this.line = line; this.text = text;
        }
        @Override public String toString() { return path + ":" + line + "  " + text; }
    }

    public static final class Replacement {
        public final File file;
        public final String before;
        public final String after;
        public final int occurrences;
        Replacement(File file, String before, String after, int occurrences) {
            this.file = file; this.before = before; this.after = after; this.occurrences = occurrences;
        }
    }

    public static List<File> sourceFiles(Workspace workspace) throws IOException {
        if (workspace == null) throw new IOException("Workspace fehlt");
        List<File> files = new ArrayList<>();
        collect(workspace, workspace.getRoot(), files);
        return files;
    }

    private static void collect(Workspace ws, File dir, List<File> files) throws IOException {
        if (files.size() >= MAX_FILES) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        Arrays.sort(children, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File child : children) {
            if (files.size() >= MAX_FILES) return;
            if (Files.isSymbolicLink(child.toPath())) continue;
            if (child.isDirectory()) {
                if (!EXCLUDED_DIRS.contains(child.getName())) collect(ws, child, files);
            } else if (child.isFile() && child.length() <= MAX_FILE_BYTES && isTextFile(child)) {
                String rel = relativePath(ws, child);
                ws.resolve(rel);
                files.add(child);
            }
        }
    }

    public static boolean isTextFile(File file) throws IOException {
        try (InputStream input = Files.newInputStream(file.toPath())) {
            byte[] sample = new byte[4096];
            int count = input.read(sample);
            for (int i = 0; i < count; i++) if (sample[i] == 0) return false;
            return true;
        }
    }

    private static String relativePath(Workspace ws, File file) throws IOException {
        String root = ws.getRoot().getCanonicalPath() + File.separator;
        String path = file.getCanonicalPath();
        if (!path.startsWith(root)) throw new IOException("Datei liegt außerhalb des Arbeits-Ordners");
        return path.substring(root.length()).replace(File.separatorChar, '/');
    }

    public static List<Match> search(Workspace ws, String query, int maxMatches) throws IOException {
        if (query == null || query.isEmpty()) throw new IllegalArgumentException("Suchtext darf nicht leer sein");
        List<Match> matches = new ArrayList<>();
        for (File f : sourceFiles(ws)) {
            String content = ws.readFile(f);
            String[] lines = content.split("\\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))) {
                    matches.add(new Match(relativePath(ws, f), i + 1, lines[i].trim()));
                    if (matches.size() >= maxMatches) return matches;
                }
            }
        }
        return matches;
    }

    public static List<Replacement> previewReplace(Workspace ws, String search, String replacement)
            throws IOException {
        if (search == null || search.isEmpty()) throw new IllegalArgumentException("Suchtext darf nicht leer sein");
        List<Replacement> changes = new ArrayList<>();
        for (File f : sourceFiles(ws)) {
            String before = ws.readFile(f);
            int count = occurrences(before, search);
            if (count > 0) changes.add(new Replacement(f, before, before.replace(search, replacement), count));
        }
        return changes;
    }

    public static int applyReplacements(Workspace ws, List<Replacement> replacements) throws IOException {
        if (replacements == null) throw new IllegalArgumentException("Änderungsvorschau fehlt");
        for (Replacement item : replacements) {
            if (!item.file.isFile() || !item.before.equals(ws.readFile(item.file)))
                throw new IOException("Datei wurde seit der Vorschau geändert: " + relativePath(ws, item.file));
        }
        int changed = 0;
        for (Replacement item : replacements) {
            ws.writeFile(item.file, item.after);
            changed += item.occurrences;
        }
        return changed;
    }

    private static int occurrences(String source, String query) {
        int count = 0, offset = 0;
        while ((offset = source.indexOf(query, offset)) >= 0) { count++; offset += query.length(); }
        return count;
    }

    public static List<Match> findSymbols(Workspace ws, String query, int maxMatches) throws IOException {
        String needle = query == null ? "" : query.toLowerCase(Locale.ROOT);
        List<Match> result = new ArrayList<>();
        if (maxMatches <= 0) return result;
        for (File f : sourceFiles(ws)) {
            String[] lines = ws.readFile(f).split("\\n", -1);
            for (int i = 0; i < lines.length; i++) {
                Matcher matcher = SYMBOL.matcher(lines[i]);
                while (matcher.find()) {
                    String name = matcher.group(1);
                    if (needle.isEmpty() || name.toLowerCase(Locale.ROOT).contains(needle)) {
                        result.add(new Match(relativePath(ws, f), i + 1, name));
                        if (result.size() >= maxMatches) return result;
                    }
                }
            }
        }
        return result;
    }

    /** Bounded, explicitly heuristic symbol map for agent context; this is not an LSP index. */
    public static String repoMap(Workspace ws, int maxSymbols) throws IOException {
        int limit = Math.max(1, Math.min(maxSymbols, 300));
        List<Match> symbols = findSymbols(ws, "", limit + 1);
        StringBuilder out = new StringBuilder("Heuristischer Symbolindex (kein LSP):\n");
        if (symbols.isEmpty()) return out.append("Keine Symbole erkannt.").toString();
        int emitted = 0;
        int visible = Math.min(limit, symbols.size());
        for (int i = 0; i < visible; i++) {
            Match symbol = symbols.get(i);
            String line = symbol.path + ":" + symbol.line + "  " + symbol.text + "\n";
            if (out.length() + line.length() > 6000) break;
            out.append(line);
            emitted++;
        }
        if (emitted < symbols.size()) out.append("… Symbolindex gekürzt.\n");
        return out.toString().trim();
    }

    /** Reports locations and categories only; matched credential values are never returned. */
    public static List<Match> scanSecrets(Workspace ws, int maxFindings) throws IOException {
        List<Match> findings = new ArrayList<>();
        for (File f : sourceFiles(ws)) {
            String[] lines = ws.readFile(f).split("\\n", -1);
            for (int i = 0; i < lines.length; i++) {
                Matcher matcher = SECRET.matcher(lines[i]);
                if (matcher.find()) {
                    String prefix = lines[i].substring(0, matcher.start(1));
                    findings.add(new Match(relativePath(ws, f), i + 1, prefix + "[REDACTED]"));
                    if (findings.size() >= maxFindings) return findings;
                }
            }
        }
        return findings;
    }

    public static List<String> dependencyOverview(Workspace ws) throws IOException {
        List<String> result = new ArrayList<>();
        for (File f : sourceFiles(ws)) {
            String name = f.getName();
            if ("package.json".equals(name)) result.addAll(packageDependencies(ws, f));
            else if ("requirements.txt".equals(name)) result.addAll(requirementsDependencies(ws, f));
            else if ("build.gradle".equals(name) || "build.gradle.kts".equals(name))
                result.addAll(gradleDependencies(ws, f));
        }
        return result;
    }

    private static List<String> packageDependencies(Workspace ws, File file) throws IOException {
        List<String> result = new ArrayList<>();
        String path = relativePath(ws, file);
        final JSONObject manifest;
        try { manifest = new JSONObject(ws.readFile(file)); }
        catch (JSONException e) { throw new IOException("Ungültiges package.json: " + path, e); }
        String[] scopes = {"dependencies", "devDependencies", "peerDependencies", "optionalDependencies"};
        for (String scope : scopes) {
            JSONObject group = manifest.optJSONObject(scope);
            if (group == null) continue;
            Iterator<String> names = group.keys();
            while (names.hasNext()) {
                String name = names.next();
                result.add(path + " · " + scope + " · " + name + "@" + group.optString(name));
            }
        }
        return result;
    }

    private static List<String> requirementsDependencies(Workspace ws, File file) throws IOException {
        List<String> result = new ArrayList<>();
        String path = relativePath(ws, file);
        String[] lines = ws.readFile(file).split("\\n");
        for (String line : lines) {
            String clean = line.split("#", 2)[0].trim();
            if (clean.isEmpty() || clean.startsWith("-") || clean.contains("://")) continue;
            Matcher matcher = REQUIREMENT.matcher(clean);
            if (matcher.find()) {
                String version = matcher.group(2) == null ? "version unspecified"
                        : matcher.group(2) + matcher.group(3);
                result.add(path + " · " + matcher.group(1) + " · " + version);
            }
        }
        return result;
    }

    private static List<String> gradleDependencies(Workspace ws, File file) throws IOException {
        List<String> result = new ArrayList<>();
        String path = relativePath(ws, file);
        String[] lines = ws.readFile(file).split("\\n");
        for (String line : lines) {
            Matcher matcher = GRADLE_DEPENDENCY.matcher(line);
            if (matcher.find()) result.add(path + " · " + matcher.group(1) + " · " + matcher.group(2));
        }
        return result;
    }

    public static String formatWhitespace(String source) {
        String[] lines = (source == null ? "" : source).replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder out = new StringBuilder();
        int end = lines.length;
        while (end > 0 && lines[end - 1].isEmpty()) end--;
        for (int i = 0; i < end; i++) {
            out.append(lines[i].replaceFirst("[ \\t]+$", ""));
            if (i < end - 1) out.append('\n');
        }
        return out.length() == 0 ? "" : out.append('\n').toString();
    }

    public static String formatFileContent(String path, String source) throws IOException {
        String lowerPath = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (lowerPath.endsWith(".json")) {
            try { return new JSONObject(source).toString(2) + "\n"; }
            catch (JSONException objectError) {
                try { return new org.json.JSONArray(source).toString(2) + "\n"; }
                catch (JSONException arrayError) {
                    throw new IOException("Ungültiges JSON: " + arrayError.getMessage(), arrayError);
                }
            }
        }
        if (lowerPath.endsWith(".xml")) return formatXml(source);
        return formatWhitespace(source);
    }

    public static List<Match> diagnostics(Workspace ws, int maxFindings) throws IOException {
        List<Match> findings = new ArrayList<>();
        for (File file : sourceFiles(ws)) {
            String path = relativePath(ws, file);
            String lower = path.toLowerCase(Locale.ROOT);
            String content = ws.readFile(file);
            String[] lines = content.split("\\n", -1);
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                if (line.matches(".*[ \\t]+$"))
                    findings.add(new Match(path, i + 1, "warning: abschließendes Leerzeichen"));
                if (line.contains("TODO") || line.contains("FIXME"))
                    findings.add(new Match(path, i + 1, "info: " + line.trim()));
                if (lower.endsWith(".json") && i == 0) {
                    try { new JSONObject(content); }
                    catch (JSONException e) {
                        findings.add(new Match(path, 1, "error: ungültiges JSON"));
                    }
                }
                if (findings.size() >= maxFindings) return findings;
            }
            if (lower.endsWith(".java") || lower.endsWith(".kt")) {
                int braces = 0;
                for (char c : content.toCharArray()) {
                    if (c == '{') braces++;
                    else if (c == '}') braces--;
                }
                if (braces != 0)
                    findings.add(new Match(path, Math.max(1, lines.length),
                            "warning: " + (braces > 0 ? "möglicherweise fehlende Klammer" : "möglicherweise zusätzliche Klammer")));
            }
            if (findings.size() >= maxFindings) return findings;
        }
        return findings;
    }

    public static List<Match> callReferences(Workspace ws, String symbol, int maxMatches) throws IOException {
        if (symbol == null || symbol.trim().isEmpty()) return new ArrayList<>();
        return search(ws, symbol.trim(), maxMatches);
    }

    public static List<String> lintSummary(Workspace ws) throws IOException {
        List<String> result = new ArrayList<>();
        List<Match> findings = diagnostics(ws, 200);
        int errors = 0, warnings = 0, infos = 0;
        for (Match finding : findings) {
            if (finding.text.startsWith("error:")) errors++;
            else if (finding.text.startsWith("warning:")) warnings++;
            else infos++;
        }
        result.add("Linter-Übersicht: " + errors + " Fehler, " + warnings
                + " Warnungen, " + infos + " Hinweise");
        for (Match finding : findings) result.add(finding.toString());
        return result;
    }

    private static String formatXml(String source) throws IOException {
        try {
            DocumentBuilderFactory builderFactory = DocumentBuilderFactory.newInstance();
            builderFactory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            builderFactory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            builderFactory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            builderFactory.setXIncludeAware(false);
            builderFactory.setExpandEntityReferences(false);
            org.w3c.dom.Document document = builderFactory.newDocumentBuilder()
                    .parse(new InputSource(new StringReader(source)));
            TransformerFactory transformerFactory = TransformerFactory.newInstance();
            transformerFactory.setFeature("http://javax.xml.XMLConstants/feature/secure-processing", true);
            javax.xml.transform.Transformer transformer = transformerFactory.newTransformer();
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
            transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
            StringWriter writer = new StringWriter();
            transformer.transform(new DOMSource(document), new StreamResult(writer));
            return writer.toString() + "\n";
        } catch (Exception e) {
            throw new IOException("XML-Formatierung fehlgeschlagen: " + e.getMessage(), e);
        }
    }

    public static String template(String id) {
        if ("java".equals(id)) return "public class Main {\n    public static void main(String[] args) {\n        System.out.println(\"Hello, world!\");\n    }\n}\n";
        if ("python".equals(id)) return "def main():\n    print(\"Hello, world!\")\n\nif __name__ == \"__main__\":\n    main()\n";
        if ("web".equals(id)) return "<!doctype html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>New project</title></head>\n<body><main><h1>Hello, world!</h1></main></body>\n</html>\n";
        throw new IllegalArgumentException("Unbekannte Vorlage: " + id);
    }

    public static List<String> templateIds() {
        return Collections.unmodifiableList(Arrays.asList("java", "python", "web"));
    }

    public static Map<String, String> starterTemplateFiles(String id) {
        Map<String, String> files = new LinkedHashMap<>();
        if ("java-gradle".equals(id)) {
            files.put("settings.gradle", "rootProject.name = 'starter-java'\n");
            files.put("build.gradle", "plugins {\n    id 'application'\n}\n\n"
                    + "application { mainClass = 'Main' }\n");
            files.put("src/main/java/Main.java", template("java"));
            files.put("README.md", "# Java starter\n\nRun with `gradle run`.\n");
        } else if ("python-package".equals(id)) {
            files.put("pyproject.toml", "[project]\nname = \"starter-python\"\n"
                    + "version = \"0.1.0\"\nrequires-python = \">=3.9\"\n\n"
                    + "[project.scripts]\nstarter-python = \"starter:main\"\n");
            files.put("starter.py", template("python"));
            files.put("tests/test_smoke.py", "from starter import main\n\n"
                    + "def test_main_runs():\n    main()\n");
            files.put("README.md", "# Python starter\n\nRun `python starter.py`.\n");
        } else if ("web-app".equals(id)) {
            files.put("index.html", "<!doctype html>\n<html lang=\"en\">\n<head>\n"
                    + "<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                    + "<title>Web starter</title>\n<link rel=\"stylesheet\" href=\"styles.css\">\n"
                    + "</head>\n<body>\n<main><h1>Hello, world!</h1></main>\n"
                    + "<script src=\"app.js\"></script>\n</body>\n</html>\n");
            files.put("styles.css", "body { font: 1rem system-ui; margin: 2rem; }\n");
            files.put("app.js", "document.querySelector('h1').textContent = 'Hello, world!';\n");
            files.put("README.md", "# Web starter\n\nOpen `index.html` in a browser.\n");
        } else if ("node-cli".equals(id)) {
            files.put("package.json", "{\n  \"name\": \"starter-cli\",\n"
                    + "  \"private\": true,\n  \"type\": \"module\",\n"
                    + "  \"scripts\": { \"start\": \"node src/index.js\" }\n}\n");
            files.put("src/index.js", "console.log('Hello, world!');\n");
            files.put("README.md", "# Node CLI starter\n\nRun `npm start`.\n");
        } else {
            throw new IllegalArgumentException("Unbekannte Projektvorlage: " + id);
        }
        return Collections.unmodifiableMap(files);
    }

    public static List<String> starterTemplateIds() {
        return Collections.unmodifiableList(Arrays.asList(
                "java-gradle", "python-package", "web-app", "node-cli"));
    }
}
