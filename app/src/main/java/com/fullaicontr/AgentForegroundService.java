package com.fullaicontr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * Foreground-Service für Agent-Läufe (DESIGN.md §13): hält die App am Leben,
 * während die Agent-Schleife (AgentLoop) Tool-Calls ausführt – auch wenn die
 * App in den Hintergrund gelegt wird oder der Bildschirm ausgeht.
 *
 * - Foreground-Notification ("🤖 Agent läuft", Channel agent_runs, IMPORTANCE_LOW)
 * - Partielles WakeLock ("fullaicontr:agent") hält die CPU wach (Deckel: 4 h)
 * - Steuerung ausschließlich über die statischen Helfer
 *   {@link #start(Context, String)} / {@link #stop(Context)}.
 */
public class AgentForegroundService extends Service {

    public static final String ACTION_START = "com.fullaicontr.START_AGENT";
    public static final String ACTION_STOP = "com.fullaicontr.STOP_AGENT";
    public static final String EXTRA_TASK = "task";

    private static final String CHANNEL_ID = "agent_runs";
    private static final int NOTIFICATION_ID = 1;

    /**
     * Max-Laufzeit-Deckel: Android 15+ beendet dataSync-FGS nach 6 h hart (onTimeout,
     * erst ab API 35 ueberschreibbar – compileSdk ist 34). Ohne eigenen Deckel wuerde der
     * System-Stopp den Agent-Lauf ueberraschen (ForegroundServiceDidNotStopInTime-
     * aehnliches Verhalten, Notification haengt, Loop laeuft ohne FGS-Schutz weiter).
     * Deshalb: eigener 6h-Handler – Lauf sauber abbrechen (CANCELLED) und Service stoppen.
     */
    private static final long MAX_RUN_MS = 6 * 60 * 60 * 1000L;

    private PowerManager.WakeLock wakeLock;
    private Handler timeoutHandler;

    @Override
    public void onCreate() {
        super.onCreate();
        timeoutHandler = new Handler(Looper.getMainLooper());
        // WakeLock: CPU wachhalten, solange der Agent arbeitet (Screen darf ausgehen).
        // Deckel 4 h statt gar keinem Timeout – falls ein Lauf nie endet, leert er nicht den Akku.
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fullaicontr:agent");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(4 * 60 * 60 * 1000L);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY; // Restart nach Kill: nichts tun
        switch (intent.getAction()) {
            case ACTION_START:
                startForeground(NOTIFICATION_ID, buildNotification(intent.getStringExtra(EXTRA_TASK)));
                scheduleMaxRunTimeout();
                break;
            case ACTION_STOP:
                cancelMaxRunTimeout();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                break;
        }
        return START_NOT_STICKY;
    }

    /** Notification mit gekürztem Task-Text (Cap 80) + Tap-Ziel MainActivity. */
    private Notification buildNotification(String task) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Agent-Läufe",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Zeigt an, solange ein Agent-Auftrag läuft");
        nm.createNotificationChannel(channel);

        PendingIntent contentIntent = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        String text = (task == null || task.isEmpty()) ? "Aufgabe" : task;
        if (text.length() > 80) text = text.substring(0, 80) + "…";

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle("🤖 Agent läuft")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(contentIntent)
                .build();
    }

    /** 6h-Deckel (neu) stellen: jeder ACTION_START resettet einen evt. alten Timer. */
    private void scheduleMaxRunTimeout() {
        if (timeoutHandler == null) return;
        cancelMaxRunTimeout();
        timeoutHandler.postDelayed(this::onMaxRunTime, MAX_RUN_MS);
    }

    private void cancelMaxRunTimeout() {
        if (timeoutHandler != null) timeoutHandler.removeCallbacksAndMessages(null);
    }

    /** Nach 6 h: Agent-Loop sauber abbrechen, Notification entfernen, Service stoppen. */
    private void onMaxRunTime() {
        AgentLoop.CANCELLED = true;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        cancelMaxRunTimeout();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;   // nicht bindbar
    }

    /** Agent-Lauf starten: ab SDK 26 muss ein Foreground-Service via startForegroundService gestartet werden. */
    public static void start(Context c, String task) {
        Intent i = new Intent(c, AgentForegroundService.class);
        i.setAction(ACTION_START);
        i.putExtra(EXTRA_TASK, task);
        ContextCompat.startForegroundService(c, i);
    }

    /** Agent-Lauf beenden: Notification entfernen, WakeLock freigeben (onDestroy), Service stoppen. */
    public static void stop(Context c) {
        Intent i = new Intent(c, AgentForegroundService.class);
        i.setAction(ACTION_STOP);
        try { c.startService(i); } catch (Exception ignored) { }   // FIX: Absturz vermeiden, wenn Service bereits gestoppt ist (API 26)
    }
}
