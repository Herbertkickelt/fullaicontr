package com.fullaicontr;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;

/**
 * 🔊 TtsManager: on-device Text-to-Speech (gratis, kein Cloud-Dienst).
 * Dünner Wrapper um {@link TextToSpeech}: init/speak/stop/shutdown, Deutsch bevorzugt
 * (Fallback Systemsprache), QUEUE_FLUSH verhindert Doppel-Vorlesen (alter Aufruf wird
 * verworfen). Alle Fehler laufen über Callback/false-Rückgabe – es wird nie gecrasht.
 */
public class TtsManager {

    /** Callback für init(): ok=true, wenn die Engine bereit und eine Sprache gesetzt ist. */
    public interface Callback { void onReady(boolean ok); }

    private static final int MAX_CHARS = 5000;   // Cap: sehr lange Agent-Antworten kürzen

    // App-Kontext (leakt nicht) für die statische available()-Prüfung
    private static Context appContext;

    private TextToSpeech tts;
    private volatile boolean speaking = false;
    private volatile boolean ready = false;

    /** true, solange gerade vorgelesen wird. */
    public boolean isSpeaking() { return speaking; }

    /** true, wenn auf dem Gerät überhaupt eine Default-TTS-Engine vorhanden ist. */
    public static boolean available() {
        try {
            if (appContext == null) return false;
            Intent probe = new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE);
            ResolveInfo ri = appContext.getPackageManager().resolveService(probe, 0);
            return ri != null;
        } catch (Exception e) {
            return false;
        }
    }

    /** Engine anlegen; onReady(ok) kommt asynchron (ok=false bei fehlender Engine). */
    public void init(Context ctx, final Callback cb) {
        appContext = ctx.getApplicationContext();
        try {
            tts = new TextToSpeech(ctx, status -> {
                ready = (status == TextToSpeech.SUCCESS) && tts != null;
                if (ready) {
                    // Deutsch bevorzugen, sonst Systemsprache; Engine-Default bleibt sonst aktiv
                    if (!okLang(trySetLanguage(Locale.GERMANY))) trySetLanguage(Locale.getDefault());
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String utteranceId) { speaking = true; }
                        @Override public void onDone(String utteranceId) { speaking = false; }
                        @Override public void onError(String utteranceId) { speaking = false; }
                    });
                }
                if (cb != null) cb.onReady(ready);
            });
        } catch (Exception e) {
            tts = null;
            ready = false;
            if (cb != null) cb.onReady(false);
        }
    }

    /**
     * Text vorlesen (Cap {@value #MAX_CHARS} Zeichen, QUEUE_FLUSH = vorheriges Vorlesen
     * wird abgebrochen → kein Doppel). @return true, wenn der Aufruf angenommen wurde.
     */
    public boolean speak(String text) {
        if (tts == null || !ready || text == null || text.trim().isEmpty()) return false;
        try {
            final String t = text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) : text;
            int r = tts.speak(t, TextToSpeech.QUEUE_FLUSH, new Bundle(), "fullaicontr_tts");
            if (r != TextToSpeech.SUCCESS) { speaking = false; return false; }
            return true;
        } catch (Exception e) {
            speaking = false;
            return false;
        }
    }

    /** Laufendes Vorlesen abbrechen. */
    public void stop() {
        try { if (tts != null) tts.stop(); } catch (Exception ignored) { }
        speaking = false;
    }

    /** Engine freigeben (onDestroy). Danach ist der Manager unbrauchbar bis init(). */
    public void shutdown() {
        stop();
        try { if (tts != null) tts.shutdown(); } catch (Exception ignored) { }
        tts = null;
        ready = false;
    }

    private int trySetLanguage(Locale l) {
        try { return tts.setLanguage(l); } catch (Exception e) { return TextToSpeech.LANG_NOT_SUPPORTED; }
    }

    private static boolean okLang(int r) {
        return r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
    }
}
