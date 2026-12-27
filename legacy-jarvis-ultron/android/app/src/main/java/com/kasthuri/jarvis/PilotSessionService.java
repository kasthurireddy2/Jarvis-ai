package com.kasthuri.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** Foreground Pilot session: visible notification, mute, stop, 10 minute limit. */
public class PilotSessionService extends Service {
    public static volatile boolean running = false;
    public static volatile boolean micMuted = false;
    public static volatile long startedAt = 0L;
    public static final long LIMIT_MS = 10 * 60 * 1000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (System.currentTimeMillis() - startedAt >= LIMIT_MS) {
                JarvisAccessibilityService.stopPilot();
                stopSelf();
                return;
            }
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) manager.notify(42, buildNotification());
            handler.postDelayed(this, 30 * 1000L);
        }
    };

    public static long remainingMs() {
        if (!running) return 0L;
        return Math.max(0L, LIMIT_MS - (System.currentTimeMillis() - startedAt));
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : String.valueOf(intent.getAction());
        if ("STOP".equals(action)) {
            JarvisAccessibilityService.stopPilot();
            stopSelf();
            return START_NOT_STICKY;
        }
        if ("TOGGLE_MUTE".equals(action)) {
            setMicMuted(!micMuted);
            if (running) {
                NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (manager != null) manager.notify(42, buildNotification());
            }
            return START_STICKY;
        }
        if (!running) {
            startedAt = System.currentTimeMillis();
            handler.removeCallbacks(ticker);
            handler.postDelayed(ticker, 30 * 1000L);
        }
        running = true;
        JarvisAccessibilityService.resumePilot();
        createChannel();
        startForeground(42, buildNotification());
        return START_STICKY;
    }

    public static void setMicMuted(boolean muted) {
        micMuted = muted;
        MainActivity.onMicMuteChanged(muted);
    }

    private Notification buildNotification() {
        long remaining = remainingMs();
        long mins = remaining / 60000L;
        long secs = (remaining % 60000L) / 1000L;
        Intent stopIntent = new Intent(this, PilotSessionService.class).setAction("STOP");
        PendingIntent stopPending = PendingIntent.getService(this, 7, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent muteIntent = new Intent(this, PilotSessionService.class).setAction("TOGGLE_MUTE");
        PendingIntent mutePending = PendingIntent.getService(this, 9, muteIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent openIntent = new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_OPEN_PILOT, true);
        PendingIntent openPending = PendingIntent.getActivity(this, 8, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "jarvis_pilot")
                : new Notification.Builder(this);
        return builder
                .setContentTitle("Jarvis Pilot session")
                .setContentText("Mic " + (micMuted ? "muted" : "on") + " · "
                        + mins + ":" + String.format("%02d", secs) + " left · auto stops at 10 min")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(openPending)
                .addAction(android.R.drawable.ic_lock_silent_mode,
                        micMuted ? "Unmute mic" : "Mute mic", mutePending)
                .addAction(android.R.drawable.ic_media_pause, "Stop Pilot", stopPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        manager.createNotificationChannel(new NotificationChannel(
                "jarvis_pilot", "Jarvis Pilot", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
