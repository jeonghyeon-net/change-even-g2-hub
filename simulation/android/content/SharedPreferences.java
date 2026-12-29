package android.content;

import java.util.*;

public class SharedPreferences {
    public interface OnSharedPreferenceChangeListener { void onChange(SharedPreferences p, String key); }
    private final Map<String,Object> data = new HashMap<>();
    private OnSharedPreferenceChangeListener listener;
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { listener = l; }
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { listener = null; }
    public boolean getBoolean(String key, boolean fallback) { return (boolean)data.getOrDefault(key, fallback); }
    public String getString(String key, String fallback) { return (String)data.getOrDefault(key, fallback); }
    public Map<String,?> getAll() { return Map.copyOf(data); }
    public SharedPreferences edit() { return this; }
    public SharedPreferences putString(String key,String value) { return put(key, value); }
    public SharedPreferences put(String key,Object value) {
        data.put(key, value);
        if (listener != null) listener.onChange(this, key);
        return this;
    }
    public void apply() {}
}
