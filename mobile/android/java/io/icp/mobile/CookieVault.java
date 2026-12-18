package io.icp.mobile;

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

/** Per-application session storage. The associated data binds ciphertext to its ICP origin. */
final class CookieVault implements IcpClient.SessionStore {
    private static final String KEY = "ICP-Session-v1";
    private static final String ENTRY = "session";
    private final SharedPreferences prefs;
    private String host;
    private String memory;

    CookieVault(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY)) return (SecretKey) store.getKey(KEY, null);
        KeyGenerator generator =
                KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(
                new KeyGenParameterSpec.Builder(
                                KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build());
        return generator.generateKey();
    }

    @Override
    public synchronized String read(String origin) {
        if (origin.equals(host)) return memory;
        String saved = prefs.getString(ENTRY, null);
        if (saved == null) return "";
        try {
            byte[] raw = Base64.decode(saved, Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, raw, 0, 12));
            cipher.updateAAD(origin.getBytes(StandardCharsets.UTF_8));
            memory = new String(cipher.doFinal(raw, 12, raw.length - 12), StandardCharsets.UTF_8);
            host = origin;
            return memory;
        } catch (Exception invalid) {
            clear();
            return "";
        }
    }

    @Override
    public synchronized void write(String origin, String cookie) {
        if (cookie.isEmpty()) {
            clear();
            return;
        }
        memory = cookie;
        host = origin;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            cipher.updateAAD(origin.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(cookie.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV();
            if (iv.length != 12) throw new IllegalStateException();
            byte[] packed = Arrays.copyOf(iv, iv.length + encrypted.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            prefs.edit().putString(ENTRY, Base64.encodeToString(packed, Base64.NO_WRAP)).commit();
        } catch (Exception unavailable) {
            // A locked or unavailable keystore allows only this process's in-memory session.
            prefs.edit().remove(ENTRY).commit();
        }
    }

    synchronized void clear() {
        host = null;
        memory = null;
        prefs.edit().remove(ENTRY).commit();
    }
}
