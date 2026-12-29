package net.jeonghyeon.g2;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Vault {
    private static synchronized Cipher cipher(String name, byte[] data) throws Exception {
        String alias = "hub." + name;
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(alias, null);
        if (key == null && data == null) {
            KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            key = gen.generateKey();
        }
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        if (data == null) c.init(Cipher.ENCRYPT_MODE, key);
        else c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, data, 0, 12));
        return c;
    }

    static void put(Context context, SharedPreferences.Editor edit, String name, String value) {
        if (value.isEmpty()) { edit.remove(name); return; }
        try {
            Cipher c = cipher(name, null);
            byte[] iv = c.getIV();
            if (iv.length != 12) throw new IllegalStateException();
            byte[] encoded = c.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] data = Arrays.copyOf(iv, 12 + encoded.length);
            System.arraycopy(encoded, 0, data, 12, encoded.length);
            edit.putString(name, Base64.encodeToString(data, Base64.NO_WRAP));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    static String get(Context context, String name) {
        return decode(name, context.getSharedPreferences("hub", 0).getString(name, ""));
    }
    static String decode(String name, String text) {
        if (text.isEmpty()) return "";
        try {
            byte[] data = Base64.decode(text, Base64.NO_WRAP);
            return new String(cipher(name, data).doFinal(data, 12, data.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
}
