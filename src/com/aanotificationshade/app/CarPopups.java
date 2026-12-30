package com.aanotificationshade.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.service.notification.NotificationListenerService.Ranking;
import android.service.notification.NotificationListenerService.RankingMap;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import androidx.car.app.connection.CarConnection;
import androidx.car.app.notification.CarAppExtender;
import androidx.car.app.notification.CarPendingIntent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pop-ups on the car screen while Android Auto is connected and AA Notification Shade isn't the
 * app on the car screen (for example while Google Maps is open). Android Auto shows a car app's
 * notification on the car screen when it carries the car extension, and pops it up when its car
 * importance is high.
 *
 * - Every new notification gets its own pop-up, from every app.
 * - Only notifications that arrive while connected pop up. The ones already on the phone when
 *   Android Auto connects don't: they just appear in the car screen's list.
 * - A quiet update (an app changing a notification without alerting) doesn't pop up again.
 * - Each pop-up removes itself after 6 seconds, from the car and the phone. On the phone they
 *   stay silent.
 * - Tapping a pop-up in the car opens AA Notification Shade there.
 */
final class CarPopups {

    private static final String CHANNEL = "car_popups";
    private static final String TAG_PREFIX = "popup:";
    private static final long TIMEOUT_MS = 6_000;

    private static boolean sStarted;
    private static volatile boolean sProjecting;
    /** True while the car screen of this app is showing. Set by ShadeScreen. */
    static volatile boolean sScreenVisible;

    private static final Map<String, Integer> sLastContent = new HashMap<>();
    private static final Set<String> sPosted = new HashSet<>();

    private CarPopups() {}

    /** Main thread. Starts watching whether the phone is connected to Android Auto. */
    static synchronized void start(Context c) {
        if (sStarted) return;
        sStarted = true;
        final Context app = c.getApplicationContext();
        try {
            new CarConnection(app).getType().observeForever(type -> {
                boolean now = type != null && type == CarConnection.CONNECTION_TYPE_PROJECTION;
                if (now != sProjecting) {
                    if (now) rememberExisting();
                    sProjecting = now;
                    CarLog.step(now ? "Phone connected to Android Auto" : "Phone disconnected from Android Auto");
                    if (!now) clearAll(app);
                }
            });
        } catch (RuntimeException e) {
            CarLog.error("can't watch the Android Auto connection", e);
        }
    }

    /**
     * Note what every notification already on the phone says, so connecting to the car doesn't
     * pop them all up. Only new ones, or ones whose words change with an alert, pop up later.
     */
    private static void rememberExisting() {
        sLastContent.clear();
        NotifListener l = NotifListener.sInstance;
        if (l == null) return;
        try {
            StatusBarNotification[] active = l.getActiveNotifications();
            if (active == null) return;
            for (StatusBarNotification sbn : active) {
                if (sbn == null) continue;
                NotifContent.Content content = NotifContent.content(sbn, null);
                sLastContent.put(sbn.getKey(), contentHash(content.title, content.text));
            }
        } catch (RuntimeException e) {
            CarLog.error("couldn't read the notifications already on the phone", e);
        }
    }

    private static int contentHash(CharSequence title, CharSequence text) {
        return (String.valueOf(title) + "\n" + String.valueOf(text)).hashCode();
    }

    static void setScreenVisible(Context c, boolean visible) {
        sScreenVisible = visible;
        if (visible) clearAll(c.getApplicationContext());
    }

    /** Main thread: a notification was posted or updated on the phone. */
    static void onPosted(Context c, StatusBarNotification sbn, RankingMap rankingMap) {
        if (sbn == null || !sProjecting || sScreenVisible) return;
        if (!Prefs.carPopups(c)) return;
        String pkg = sbn.getPackageName();
        if (pkg.equals(c.getPackageName())) return;
        if (Prefs.hiddenApps(c).contains(pkg)) return;
        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) return;
        if (ShadeModel.isMedia(n) || ShadeModel.isCall(n)) return;
        Ranking r = new Ranking();
        boolean hasRanking = rankingMap != null && rankingMap.getRanking(sbn.getKey(), r);
        if (!ShadeModel.isVisibleInShade(sbn, hasRanking ? r : null)) return;
        // Only notifications that alert on the phone pop up in the car; silent ones stay quiet.
        if (hasRanking && r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) return;

        NotifContent.Content content = NotifContent.content(sbn, hasRanking ? r : null);
        CharSequence title = content.title;
        CharSequence text = content.text;
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(text)) return;

        // An update that changes nothing visible (a progress tick, a re-post) doesn't pop up again,
        // and neither does an update the app marked as quiet.
        int hash = contentHash(title, text);
        Integer before = sLastContent.put(sbn.getKey(), hash);
        if (before != null && before == hash) return;
        if (before != null && (n.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0) return;

        post(c, sbn, title, text, content.avatar);
    }

    private static void post(Context c, StatusBarNotification sbn, CharSequence title,
                             CharSequence text, Icon avatar) {
        String pkg = sbn.getPackageName();
        String tag = TAG_PREFIX + sbn.getKey();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL) == null) {
            // Low importance: quiet on the phone. The car gets its own importance below.
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Car pop-ups", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shows new notifications on the car screen when AA Notification Shade isn't open there.");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        synchronized (sPosted) { if (sPosted.size() > 200) sPosted.clear(); }
        if (!nm.areNotificationsEnabled()) {
            CarLog.step("Car pop-up skipped: notifications for AA Notification Shade are turned off on the phone");
            return;
        }
        CharSequence appName = NotifContent.appName(c, sbn);
        Bitmap large = avatar != null ? circle(c, avatar) : appIcon(c, pkg);

        Intent open = new Intent(Intent.ACTION_VIEW).setComponent(new ComponentName(c, CarShadeService.class));
        PendingIntent openInCar;
        try {
            openInCar = CarPendingIntent.getCarApp(c, 0, open, PendingIntent.FLAG_IMMUTABLE);
        } catch (RuntimeException e) {
            openInCar = null;
        }

        CarAppExtender.Builder car = new CarAppExtender.Builder()
                .setContentTitle(TextUtils.isEmpty(title) ? appName : title)
                .setContentText(text == null ? "" : text)
                .setSmallIcon(R.drawable.ic_launcher_mono)
                .setImportance(NotificationManager.IMPORTANCE_HIGH);
        if (large != null) car.setLargeIcon(large);
        if (openInCar != null) car.setContentIntent(openInCar);

        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_mono)
                .setContentTitle(TextUtils.isEmpty(title) ? appName : title)
                .setContentText(text)
                .setSubText(appName)
                .setWhen(sbn.getNotification().when > 0 ? sbn.getNotification().when : sbn.getPostTime())
                .setShowWhen(true)
                .setTimeoutAfter(TIMEOUT_MS)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE);
        if (large != null) b.setLargeIcon(large);
        if (openInCar != null) b.setContentIntent(openInCar);
        car.build().extend(b);
        try {
            nm.notify(tag, 1, b.build());
            synchronized (sPosted) { sPosted.add(tag); }
        } catch (RuntimeException e) {
            CarLog.error("car pop-up failed", e);
        }
    }

    static void clearAll(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        synchronized (sPosted) {
            for (String tag : sPosted) nm.cancel(tag, 1);
            sPosted.clear();
        }
    }

    private static Bitmap appIcon(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            Drawable d = launch != null ? pm.getActivityIcon(launch) : pm.getApplicationIcon(pkg);
            return draw(d, 128);
        } catch (Exception e) {
            return null;
        }
    }

    private static Bitmap circle(Context c, Icon icon) {
        try {
            Drawable d = icon.loadDrawable(c);
            if (d == null) return null;
            Bitmap src = draw(d, 128);
            Bitmap out = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            new Canvas(out).drawOval(new RectF(0, 0, 128, 128), p);
            return out;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Bitmap draw(Drawable d, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, size, size);
        d.draw(c);
        return b;
    }
}
