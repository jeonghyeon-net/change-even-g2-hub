package android.app;

import android.content.*;
import android.os.IBinder;

public abstract class Service {
    protected static final int START_NOT_STICKY = 2;
    public boolean stopped;
    public final SharedPreferences settings = new SharedPreferences();
    public abstract IBinder onBind(Intent intent);
    public abstract int onStartCommand(Intent intent,int flags,int id);
    public void onCreate() {}
    public void onDestroy() {}
    public void stopSelf(int id) { stopped = true; }
    public SharedPreferences getSharedPreferences(String key,int flags) { return settings; }
    public <T> T getSystemService(Class<T> cls) { return cls.cast(new NotificationManager()); }
    public void startForeground(int id,Notification notice) {}
    public String getPackageName() { return "net.jeonghyeon.g2"; }
    public void sendBroadcast(Intent intent) {}
    public Service getPackageManager() { return this; }
    public Intent getLaunchIntentForPackage(String pkg) { return null; }
}
