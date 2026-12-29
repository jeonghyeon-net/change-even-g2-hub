package net.jeonghyeon.g2;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.time.ZonedDateTime;

/** One-way, local only. No access to notification actions or past notifications. */
public final class MirrorService extends NotificationListenerService {
    private final MirrorPolicy policy = new MirrorPolicy();

    @Override public void onNotificationPosted(StatusBarNotification item) {
        try { forward(item); }
        catch (RuntimeException ignored) { /* Untrusted extras, profile changes or access revoked: discard. */ }
    }

    private void forward(StatusBarNotification item) {
        String app = item.getPackageName();
        if (getPackageName().equals(app) || !Process.myUserHandle().equals(item.getUser())) return;
        SharedPreferences prefs = getSharedPreferences("mirror",MODE_PRIVATE);
        if (!prefs.getBoolean("enabled",false)) return;
        Notification n = item.getNotification();
        boolean nav = Notification.CATEGORY_NAVIGATION.equals(n.category);
        if (!MirrorPolicy.allowed(prefs.getString("allowed",""),app,item.isOngoing(),nav,prefs.getBoolean("nav",false))
                || n.visibility == Notification.VISIBILITY_SECRET || n.extras == null
                || (n.flags & Notification.FLAG_GROUP_SUMMARY)!=0
                || getSystemService(KeyguardManager.class).isDeviceLocked()
                || getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL) return;
        String title = MirrorPolicy.clean(n.extras.getCharSequence(Notification.EXTRA_TITLE),64);
        String text = nav || prefs.getBoolean("body",false)
                ? MirrorPolicy.clean(n.extras.getCharSequence(Notification.EXTRA_TEXT),180) : "";
        if (!policy.accept(app,title,text,SystemClock.elapsedRealtime())) return;
        String label = app;
        try {
            PackageManager pm = getPackageManager();
            label = MirrorPolicy.clean(pm.getApplicationLabel(pm.getApplicationInfo(app,0)),48);
        } catch (PackageManager.NameNotFoundException ignored) { }
        HubService.mirror(MirrorPolicy.payload(app,label,title,text,System.currentTimeMillis(),ZonedDateTime.now()));
    }
}
