package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/** App-private, atomic recovery snapshots for unsaved editor buffers. */
public final class EditorRecoveryStore {
    private static final int MAX_BUFFERS = 20;
    private static final int MAX_CONTENT_CHARS = 512 * 1024;
    private final File directory;

    public static final class Draft {
        public final String path;
        public final String original;
        public final String content;
        Draft(String path, String original, String content) {
            this.path = path; this.original = original; this.content = content;
        }
    }

    public EditorRecoveryStore(File appFilesDir) {
        directory = new File(appFilesDir, "editor-recovery");
    }

    public synchronized void save(String project, List<Draft> drafts) throws IOException {
        if (drafts == null || drafts.isEmpty()) {
            clear(project);
            return;
        }
        if (drafts.size() > MAX_BUFFERS) throw new IOException("Zu viele offene Dateien für die Wiederherstellung");
        JSONArray files = new JSONArray();
        int totalChars = 0;
        for (Draft draft : drafts) {
            if (draft.path == null || draft.path.isEmpty() || draft.original == null || draft.content == null)
                throw new IOException("Ungültiger Wiederherstellungsentwurf");
            if (draft.content.length() > MAX_CONTENT_CHARS || draft.original.length() > MAX_CONTENT_CHARS)
                throw new IOException("Entwurf überschreitet das Dateigrößenlimit");
            totalChars += draft.content.length() + draft.original.length();
            if (totalChars > MAX_CONTENT_CHARS * 4)
                throw new IOException("Wiederherstellungssnapshot ist zu groß");
            JSONObject item = new JSONObject();
            try {
                item.put("path", draft.path);
                item.put("original", draft.original);
                item.put("content", draft.content);
                files.put(item);
            } catch (JSONException e) {
                throw new IOException("Wiederherstellung konnte nicht serialisiert werden", e);
            }
        }
        JSONObject snapshot = new JSONObject();
        try {
            snapshot.put("project", project == null ? "" : project);
            snapshot.put("files", files);
        } catch (JSONException e) {
            throw new IOException("Wiederherstellung konnte nicht serialisiert werden", e);
        }
        if (!directory.exists() && !directory.mkdirs())
            throw new IOException("Wiederherstellungsordner konnte nicht angelegt werden");
        File target = snapshotFile(project);
        File temp = new File(directory, target.getName() + ".tmp" + System.nanoTime());
        try {
            try (FileOutputStream output = new FileOutputStream(temp)) {
                output.write(snapshot.toString().getBytes(StandardCharsets.UTF_8));
                output.getFD().sync();
            }
            try {
                Files.move(temp.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            if (temp.exists() && !temp.delete()) temp.deleteOnExit();
        }
    }

    public synchronized List<Draft> load(String project) throws IOException {
        File file = snapshotFile(project);
        if (!file.isFile()) return new ArrayList<>();
        if (file.length() > MAX_CONTENT_CHARS * 10L)
            throw new IOException("Wiederherstellungssnapshot ist beschädigt oder zu groß");
        byte[] bytes = new byte[(int) file.length()];
        try (FileInputStream input = new FileInputStream(file)) {
            int offset = 0, count;
            while (offset < bytes.length && (count = input.read(bytes, offset, bytes.length - offset)) > 0)
                offset += count;
            if (offset != bytes.length) throw new IOException("Wiederherstellungssnapshot unvollständig");
        }
        try {
            JSONObject snapshot = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            if (!snapshot.optString("project", "").equals(project == null ? "" : project))
                throw new IOException("Wiederherstellung gehört zu einem anderen Projekt");
            JSONArray files = snapshot.getJSONArray("files");
            if (files.length() > MAX_BUFFERS) throw new IOException("Zu viele Wiederherstellungsdateien");
            List<Draft> drafts = new ArrayList<>();
            for (int i = 0; i < files.length(); i++) {
                JSONObject item = files.getJSONObject(i);
                String original = item.getString("original");
                String content = item.getString("content");
                if (original.length() > MAX_CONTENT_CHARS || content.length() > MAX_CONTENT_CHARS)
                    throw new IOException("Wiederherstellungsdatei überschreitet das Größenlimit");
                drafts.add(new Draft(item.getString("path"), original, content));
            }
            return drafts;
        } catch (JSONException e) {
            throw new IOException("Wiederherstellungssnapshot ist ungültig", e);
        }
    }

    public synchronized void clear(String project) throws IOException {
        File file = snapshotFile(project);
        if (file.exists() && !file.delete()) throw new IOException("Wiederherstellung konnte nicht gelöscht werden");
    }

    private File snapshotFile(String project) throws IOException {
        String identity = (project == null ? "" : project).getBytes(StandardCharsets.UTF_8).length
                + ":" + (project == null ? "" : project);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (byte b : digest) name.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
            return new File(directory, name + ".json");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 ist nicht verfügbar", e);
        }
    }
}
