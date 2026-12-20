package in.picswipe.studio;

import static android.provider.MediaStore.MediaColumns.*;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.util.Log;

import org.json.*;

import java.util.*;

public final class ShrinkService extends Service {
    static final int ID = 374;
    static volatile boolean running, stopping;
    static volatile int progress, number;
    static volatile Thread worker;
    static final String CHANNEL = "shrink";
    NotificationManager nm;
    SharedPreferences prefs;
    PowerManager.WakeLock wake;
    boolean hi;

    static SharedPreferences db(Context c) {
        return c.getSharedPreferences("jobs", MODE_PRIVATE);
    }

    static JSONArray jobs(Context c) {
        try {
            return new JSONArray(db(c).getString("list", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static boolean pending(JSONArray jobs) {
        for (int i = 0; i < jobs.length(); i++)
            if (jobs.optJSONObject(i).optString("state").equals("waiting")) return true;
        return false;
    }

    static void submit(Context c, List<Catalog.Photo> photos, boolean exact) throws Exception {
        if (running) throw new IllegalStateException();
        JSONArray queue = new JSONArray();
        for (Catalog.Photo p : photos)
            queue.put(
                    new JSONObject()
                            .put("src", p.uri.toString())
                            .put("name", p.name)
                            .put("size", p.bytes)
                            .put("stamp", p.modified)
                            .put("state", "waiting"));
        if (!db(c).edit().putString("list", queue.toString()).putBoolean("exact", exact).commit())
            throw new Exception();
        launch(c);
    }

    static void launch(Context c) {
        if (running) return;
        stopping = false;
        progress = 0;
        number = 0;
        running = true;
        try {
            c.startForegroundService(new Intent(c, ShrinkService.class));
        } catch (RuntimeException e) {
            running = false;
            throw e;
        }
    }

    static void pause() {
        stopping = true;
        Thread t = worker;
        if (t != null) t.interrupt();
    }

    public IBinder onBind(Intent i) {
        return null;
    }

    public void onCreate() {
        super.onCreate();
        prefs = db(this);
        hi = getSharedPreferences("picswipe", MODE_PRIVATE).getBoolean("hi", true);
        nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(
                new NotificationChannel(
                        CHANNEL,
                        hi ? "वीडियो" : "Video processing",
                        NotificationManager.IMPORTANCE_LOW));
    }

    Notification notice(String message, int percent) {
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        42,
                        new Intent(this, Compress.class)
                                .addFlags(
                                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                                                | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder n =
                new Notification.Builder(this, CHANNEL)
                        .setSmallIcon(R.drawable.ic_video)
                        .setContentTitle(hi ? "PicSwipe 3 · वीडियो" : "PicSwipe 3 · Videos")
                        .setContentText(message)
                        .setContentIntent(open)
                        .setOnlyAlertOnce(true);
        if (percent >= 0) {
            PendingIntent stop =
                    PendingIntent.getService(
                            this,
                            1,
                            new Intent(this, ShrinkService.class).setAction("pause"),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            n.addAction(
                    new Notification.Action.Builder(
                                    android.R.drawable.ic_media_pause, hi ? "रोकें" : "Pause", stop)
                            .build());
            n.setOngoing(true).setProgress(100, percent, false);
        } else n.setAutoCancel(true);
        return n.build();
    }

    public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && "pause".equals(intent.getAction())) {
            pause();
            if (worker == null) {
                running = false;
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (worker != null) return START_REDELIVER_INTENT;
        try {
            startForeground(
                    ID,
                    notice(hi ? "तैयार हो रहा है…" : "Preparing…", 0),
                    Build.VERSION.SDK_INT >= 35
                            ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                            : ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            wake =
                    getSystemService(PowerManager.class)
                            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PicSwipe:Video");
            wake.acquire(6L * 60 * 60 * 1000);
            running = true;
            worker = new Thread(this::run, "PicSwipe compressor");
            worker.start();
            return START_REDELIVER_INTENT;
        } catch (Exception ex) {
            running = false;
            release();
            stopSelf();
            return START_NOT_STICKY;
        }
    }

    void release() {
        if (wake != null && wake.isHeld()) wake.release();
    }

    public void onTimeout(int id, int type) {
        pause();
        release();
        stopSelf();
    }

    public void onDestroy() {
        if (worker != null) pause();
        release();
        super.onDestroy();
    }

    static boolean unchanged(Context c, JSONObject o) {
        try (Cursor cur =
                c.getContentResolver()
                        .query(
                                Uri.parse(o.getString("src")),
                                new String[] {SIZE, DATE_MODIFIED, DISPLAY_NAME},
                                null,
                                null,
                                null)) {
            return cur != null
                    && cur.moveToFirst()
                    && cur.getLong(0) == o.getLong("size")
                    && cur.getLong(1) == o.getLong("stamp")
                    && o.getString("name").equals(cur.getString(2));
        } catch (Exception e) {
            return false;
        }
    }

    long last;

    void report(int p, int length) {
        progress = p;
        long now = SystemClock.elapsedRealtime();
        if (p != 0 && now - last < 900) return;
        last = now;
        try {
            nm.notify(ID, notice(number + " / " + length + "    ·    " + p + "%", p));
        } catch (Exception ignored) {
        }
    }

    void run() {
        JSONArray jobs = jobs(this);
        boolean exact = prefs.getBoolean("exact", true);
        try {
            for (int i = 0; i < jobs.length() && !stopping; i++) {
                JSONObject o = jobs.getJSONObject(i);
                if (!o.getString("state").equals("waiting")) continue;
                number = i + 1;
                report(0, jobs.length());
                try {
                    if (!unchanged(this, o)) throw new VideoJob.Skip("changed");
                    VideoJob job =
                            new VideoJob(
                                    this,
                                    Uri.parse(o.getString("src")),
                                    o.getLong("size"),
                                    exact,
                                    p -> report(p, jobs.length()));
                    Uri result = job.run();
                    o.put("out", result.toString())
                            .put("newSize", job.size)
                            .put("codec", job.codec)
                            .put("state", "done");
                } catch (Exception | OutOfMemoryError ex) {
                    if (stopping || Thread.currentThread().isInterrupted()) break;
                    Log.w(
                            "ShrinkJob",
                            "Could not process item "
                                    + number
                                    + " ("
                                    + ex.getClass().getSimpleName()
                                    + ")");
                    o.put("state", ex instanceof VideoJob.Skip ? ex.getMessage() : "failed");
                }
                prefs.edit().putString("list", jobs.toString()).commit();
            }
        } catch (Exception ignored) {
        } finally {
            new Handler(Looper.getMainLooper())
                    .post(
                            () -> {
                                boolean paused = pending(jobs);
                                release();
                                worker = null;
                                running = false;
                                stopping = false;
                                stopForeground(STOP_FOREGROUND_REMOVE);
                                stopSelf();
                                try {
                                    nm.notify(
                                            ID + 1,
                                            notice(
                                                    paused
                                                            ? (hi
                                                                    ? "रुका है · जारी रखने के लिए"
                                                                          + " टैप करें"
                                                                    : "Paused · Tap to resume")
                                                            : (hi
                                                                    ? "नतीजे देखें"
                                                                    : "Review results"),
                                                    -1));
                                } catch (Exception ignored) {
                                }
                            });
        }
    }
}
