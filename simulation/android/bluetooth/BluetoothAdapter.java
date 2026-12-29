package android.bluetooth;
public class BluetoothAdapter {
    public static boolean checkBluetoothAddress(String s) { return s.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}"); }
}
