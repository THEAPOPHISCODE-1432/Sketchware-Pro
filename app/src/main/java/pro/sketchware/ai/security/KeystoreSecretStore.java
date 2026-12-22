package pro.sketchware.ai.security;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Android Keystore backed AES-256-GCM credential store (minSdk 26+).
 * Secrets are encrypted under a hardware/OS-backed Keystore key and never stored in plaintext.
 */
public final class KeystoreSecretStore implements SecretStore {

    private static final String TAG = "KeystoreSecretStore";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "pro.sketchware.ai.secrets.v1";
    private static final String PREFS_NAME = "ai_studio_keystore_secrets";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final byte FORMAT_VERSION = 1;

    private final SharedPreferences prefs;
    private final Object cryptoLock = new Object();

    public KeystoreSecretStore(@NonNull Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @Override
    public void putSecret(@NonNull String key, @NonNull String value) {
        validateKey(key);
        if (value == null || value.isEmpty()) {
            removeSecret(key);
            return;
        }
        synchronized (cryptoLock) {
            try {
                SecretKey secretKey = getOrCreateKey();
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.ENCRYPT_MODE, secretKey);
                byte[] iv = cipher.getIV();
                byte[] ciphertext = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
                ByteBuffer buffer = ByteBuffer.allocate(2 + iv.length + ciphertext.length);
                buffer.put(FORMAT_VERSION);
                buffer.put((byte) iv.length);
                buffer.put(iv);
                buffer.put(ciphertext);
                String encoded = Base64.encodeToString(buffer.array(), Base64.NO_WRAP);
                prefs.edit().putString(key, encoded).apply();
            } catch (Exception e) {
                throw new IllegalStateException("Failed to encrypt secret with Android Keystore", e);
            }
        }
    }

    @Override
    @Nullable
    public String getSecret(@NonNull String key) {
        validateKey(key);
        String encoded = prefs.getString(key, null);
        if (encoded == null || encoded.isEmpty()) {
            return null;
        }
        synchronized (cryptoLock) {
            try {
                byte[] payload = Base64.decode(encoded, Base64.NO_WRAP);
                if (payload.length < 16) {
                    return null;
                }
                ByteBuffer buffer = ByteBuffer.wrap(payload);
                byte version = buffer.get();
                if (version != FORMAT_VERSION) {
                    return null;
                }
                int ivLen = buffer.get() & 0xFF;
                if (ivLen < 12 || ivLen > 32 || buffer.remaining() <= ivLen) {
                    return null;
                }
                byte[] iv = new byte[ivLen];
                buffer.get(iv);
                byte[] ciphertext = new byte[buffer.remaining()];
                buffer.get(ciphertext);

                SecretKey secretKey = getOrCreateKey();
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
                byte[] plaintext = cipher.doFinal(ciphertext);
                return new String(plaintext, StandardCharsets.UTF_8);
            } catch (Exception e) {
                Log.w(TAG, "Unable to decrypt stored secret entry (" + e.getClass().getSimpleName() + ")");
                return null;
            }
        }
    }

    @Override
    public void removeSecret(@NonNull String key) {
        validateKey(key);
        prefs.edit().remove(key).apply();
    }

    @Override
    public void removeSecretsByPrefix(@NonNull String prefix) {
        if (prefix.isEmpty()) {
            return;
        }
        List<String> keysToRemove = new ArrayList<>();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(prefix)) {
                keysToRemove.add(key);
            }
        }
        if (keysToRemove.isEmpty()) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : keysToRemove) {
            editor.remove(key);
        }
        editor.apply();
    }

    @Override
    public boolean containsSecret(@NonNull String key) {
        validateKey(key);
        String encoded = prefs.getString(key, null);
        return encoded != null && !encoded.isEmpty();
    }

    private static void validateKey(String key) {
        if (key == null || key.trim().isEmpty()) {
            throw new IllegalArgumentException("Secret key must not be blank");
        }
    }

    private SecretKey getOrCreateKey() throws GeneralSecurityException, java.io.IOException {
        KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
        keyStore.load(null);
        KeyStore.Entry entry = keyStore.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry secretKeyEntry) {
            return secretKeyEntry.getSecretKey();
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
        )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        generator.init(spec);
        return generator.generateKey();
    }
}
