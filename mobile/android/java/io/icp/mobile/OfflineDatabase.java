package io.icp.mobile;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseCorruptException;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Iterator;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Application-private storage. Only the native bridge's serial worker accesses this helper. */
final class OfflineDatabase extends SQLiteOpenHelper {
    private static final String ALIAS = "ICP-Offline-v1";
    private static final int CHUNK = 128 * 1024;

    OfflineDatabase(Context context) {
        // Android's default corruption handler deletes the DB. Pending changes may exist only here.
        super(context, "offline.db", null, 1, db -> {
            throw new SQLiteDatabaseCorruptException("Cannot read offline database");
        });
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE chunks (entry TEXT NOT NULL, part INTEGER NOT NULL,"
                + " payload BLOB NOT NULL, PRIMARY KEY (entry, part))");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("No offline database migration");
    }

    private static SecretKey secret(SQLiteDatabase db) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        // Never create a replacement key for unreadable records.
        if (DatabaseUtils.queryNumEntries(db, "chunks") != 0) throw new IllegalStateException();
        KeyGenerator generator =
                KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(
                new KeyGenParameterSpec.Builder(
                                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build());
        return generator.generateKey();
    }

    private static String entry(String origin, String key) throws Exception {
        byte[] identity = (origin + '\0' + key).getBytes(StandardCharsets.UTF_8);
        return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(identity), Base64.NO_WRAP);
    }

    String read(String origin, String key) throws Exception {
        String entry = entry(origin, key);
        SQLiteDatabase db = getReadableDatabase();
        byte[] iv;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Cursor rows = db.rawQuery(
                "SELECT part, payload FROM chunks WHERE entry = ? ORDER BY part",
                new String[] {entry})) {
            if (!rows.moveToFirst()) return null;
            if (rows.getInt(0) != 0) throw new IllegalStateException();
            iv = rows.getBlob(1);
            int part = 1;
            while (rows.moveToNext()) {
                if (rows.getInt(0) != part++) throw new IllegalStateException();
                bytes.write(rows.getBlob(1));
            }
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, secret(db), new GCMParameterSpec(128, iv));
        cipher.updateAAD(entry.getBytes(StandardCharsets.UTF_8));
        return new String(cipher.doFinal(bytes.toByteArray()), StandardCharsets.UTF_8);
    }

    void write(String origin, JSONObject values) throws Exception {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            SecretKey key = secret(db);
            for (Iterator<String> it = values.keys(); it.hasNext(); ) {
                String name = it.next();
                Object value = values.get(name);
                String entry = entry(origin, name);
                db.delete("chunks", "entry = ?", new String[] {entry});
                if (value == JSONObject.NULL) continue;
                if (!(value instanceof String)) throw new IllegalArgumentException();
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key);
                cipher.updateAAD(entry.getBytes(StandardCharsets.UTF_8));
                byte[] encrypted = cipher.doFinal(((String) value).getBytes(StandardCharsets.UTF_8));
                // Authenticate the complete value, then split it so each row fits in CursorWindow.
                insert(db, entry, 0, cipher.getIV());
                for (int i = 0; i < encrypted.length; i += CHUNK) {
                    insert(db, entry, 1 + i / CHUNK,
                            Arrays.copyOfRange(encrypted, i, Math.min(i + CHUNK, encrypted.length)));
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void insert(SQLiteDatabase db, String entry, int part, byte[] payload) {
        ContentValues row = new ContentValues();
        row.put("entry", entry);
        row.put("part", part);
        row.put("payload", payload);
        db.insertOrThrow("chunks", null, row);
    }
}
