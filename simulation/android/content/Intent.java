package android.content;

import java.util.*;

public class Intent {
    private final Map<String,String> extras = new HashMap<>();
    private String action;
    public Intent(String s) { action = s; }
    public Intent(Object context, Class<?> cls) {}
    public Intent setAction(String s) { action = s; return this; }
    public Intent setPackage(String pkg) { return this; }
    public String getAction() { return action; }
    public Intent putExtra(String key, String value) { extras.put(key, value); return this; }
    public String getStringExtra(String key) { return extras.get(key); }
}
