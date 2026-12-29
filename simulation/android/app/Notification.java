package android.app;
public class Notification {
    public static class Builder {
        public Builder(Service s,String channel) {}
        public Builder setSmallIcon(int icon) { return this; }
        public Builder setContentText(String s) { return this; }
        public Builder setContentTitle(String s) { return this; }
        public Builder setContentIntent(PendingIntent i) { return this; }
        public Builder setOngoing(boolean b) { return this; }
        public Builder setTimeoutAfter(long ms) { return this; }
        public Builder setAutoCancel(boolean b) { return this; }
        public Builder addAction(Action a) { return this; }
        public Notification build() { return new Notification(); }
    }
    public static class Action {
        public static class Builder {
            public Builder(Object icon, String label, PendingIntent i) {}
            public Action build() { return new Action(); }
        }
    }
}
