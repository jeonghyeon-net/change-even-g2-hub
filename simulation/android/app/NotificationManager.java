package android.app;
public class NotificationManager {
    public static final int IMPORTANCE_LOW=2, IMPORTANCE_DEFAULT=3;
    public boolean areNotificationsEnabled() { return false; }
    public void notify(int id, Notification notice) {}
    public void createNotificationChannel(NotificationChannel channel) {}
}
