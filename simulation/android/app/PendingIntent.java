package android.app;
import android.content.Intent;
public class PendingIntent {
    public static final int FLAG_IMMUTABLE=1, FLAG_UPDATE_CURRENT=2, FLAG_CANCEL_CURRENT=4;
    public static PendingIntent getActivity(Service s,int id,Intent i,int flags) { return new PendingIntent(); }
    public static PendingIntent getService(Service s,int id,Intent i,int flags) { return new PendingIntent(); }
}
