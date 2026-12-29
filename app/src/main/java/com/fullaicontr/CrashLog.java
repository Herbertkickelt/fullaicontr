package com.fullaicontr;

import android.content.Context;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/**
 * Crash-Diagnose: installiert einen UncaughtExceptionHandler, der den Stacktrace in
 * crash-last.txt schreibt. MainActivity zeigt die Datei beim nächsten Start kopierbar an,
 * damit der Nutzer den Fehler melden kann (ohne adb/logcat).
 */
public final class CrashLog {

    private CrashLog() { }

    public static File file(Context ctx) {
        return new File(ctx.getExternalFilesDir(null) != null
                ? ctx.getExternalFilesDir(null) : ctx.getFilesDir(), "crash-last.txt");
    }

    /** Ruft尽早 installieren (in onCreate, VOR allem anderen). */
    public static void install(Context ctx) {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        final Context app = ctx.getApplicationContext();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringBuilder sb = new StringBuilder();
                sb.append("App-Version: ").append(appVersion(app)).append('\n');
                sb.append("Thread: ").append(t.getName()).append('\n');
                sb.append("Exception: ").append(e.getClass().getName()).append(": ")
                  .append(e.getMessage()).append('\n');
                StackTraceElement[] st = e.getStackTrace();
                for (int i = 0; i < st.length && i < 40; i++) sb.append("  at ").append(st[i]).append('\n');
                if (e.getCause() != null) {
                    sb.append("Cause: ").append(e.getCause()).append('\n');
                    for (int i = 0; i < e.getCause().getStackTrace().length && i < 15; i++)
                        sb.append("  at ").append(e.getCause().getStackTrace()[i]).append('\n');
                }
                try (FileWriter w = new FileWriter(file(app), false)) { w.write(sb.toString()); }
            } catch (Throwable ignored) { }
            if (previous != null) previous.uncaughtException(t, e);   // System-Dialog/Prozess-Ende wie gewohnt
        });
    }

    /** Nicht-tödlicher Fehler: an crash-last.txt anhängen (UI läuft weiter). */
    public static void note(Context ctx, String msg) {
        try (FileWriter w = new FileWriter(file(ctx), true)) {
            w.write("\n[non-fatal] " + msg + '\n');
        } catch (Throwable ignored) { }
    }

    /** Letzten Crash als Text lesen (null = keiner). */
    public static String last(Context ctx) {
        try {
            File f = file(ctx);
            if (!f.exists()) return null;
            byte[] data = new byte[(int) Math.min(f.length(), 60000)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int n = in.read(data);
                return n > 0 ? new String(data, 0, n, java.nio.charset.StandardCharsets.UTF_8) : null;
            }
        } catch (Exception e) { return null; }
    }

    public static void clear(Context ctx) {
        try { file(ctx).delete(); } catch (Exception ignored) { }
    }

    private static String appVersion(Context ctx) {
        try {
            android.content.pm.PackageInfo pi = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Exception e) { return "?"; }
    }
}
