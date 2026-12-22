package pro.sketchware.ai.build;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;

import pro.sketchware.ai.model.SigningConfig;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.KeystoreSecretStore;
import pro.sketchware.ai.security.SecretStore;

/**
 * Manages APK/AAB signing metadata while keeping keystore and key passwords encrypted inside {@link SecretStore}.
 */
public final class SigningConfigRepository {

    private static final String KEY_PREFIX_CONFIG = "signing_config:";
    private static final String KEY_PREFIX_STORE_PW = "signing_store_pw:";
    private static final String KEY_PREFIX_KEY_PW = "signing_key_pw:";

    private final AiProviderRepository.ConfigStorage configStorage;
    private final SecretStore secretStore;
    private final Gson gson = new Gson();
    private final Object lock = new Object();

    public SigningConfigRepository(@NonNull Context context) {
        this(new AiProviderRepository.SharedPrefsConfigStorage(context), new KeystoreSecretStore(context));
    }

    public SigningConfigRepository(@NonNull AiProviderRepository.ConfigStorage configStorage,
                                   @NonNull SecretStore secretStore) {
        this.configStorage = configStorage;
        this.secretStore = secretStore;
    }

    @NonNull
    public SigningConfig getConfig(@NonNull String projectId, @NonNull String defaultKeystorePath) {
        String key = normalizeId(projectId);
        synchronized (lock) {
            String raw = configStorage.readString(KEY_PREFIX_CONFIG + key);
            if (raw == null || raw.trim().isEmpty()) {
                return SigningConfig.defaults(defaultKeystorePath);
            }
            try {
                SigningConfig parsed = gson.fromJson(raw, SigningConfig.class);
                return parsed != null ? parsed : SigningConfig.defaults(defaultKeystorePath);
            } catch (RuntimeException e) {
                return SigningConfig.defaults(defaultKeystorePath);
            }
        }
    }

    @NonNull
    public SigningConfig saveConfig(@NonNull String projectId,
                                    @NonNull SigningConfig config,
                                    @Nullable String newStorePassword,
                                    @Nullable String newKeyPassword,
                                    boolean clearPasswords) {
        String key = normalizeId(projectId);
        if (!config.isUseTestkeyFallback() && !config.hasCustomKeystoreConfigured()) {
            throw new IllegalArgumentException(
                    "Keystore path and alias are required unless testkey signing is enabled");
        }
        synchronized (lock) {
            configStorage.writeString(KEY_PREFIX_CONFIG + key, gson.toJson(config));
            if (clearPasswords) {
                secretStore.removeSecret(KEY_PREFIX_STORE_PW + key);
                secretStore.removeSecret(KEY_PREFIX_KEY_PW + key);
            } else {
                if (newStorePassword != null && !newStorePassword.isEmpty()) {
                    secretStore.putSecret(KEY_PREFIX_STORE_PW + key, newStorePassword);
                }
                if (newKeyPassword != null && !newKeyPassword.isEmpty()) {
                    secretStore.putSecret(KEY_PREFIX_KEY_PW + key, newKeyPassword);
                }
            }
            return config;
        }
    }

    @Nullable
    public String getStorePassword(@NonNull String projectId) {
        return secretStore.getSecret(KEY_PREFIX_STORE_PW + normalizeId(projectId));
    }

    @Nullable
    public String getKeyPassword(@NonNull String projectId) {
        return secretStore.getSecret(KEY_PREFIX_KEY_PW + normalizeId(projectId));
    }

    public boolean hasPasswordsSaved(@NonNull String projectId) {
        String id = normalizeId(projectId);
        return secretStore.containsSecret(KEY_PREFIX_STORE_PW + id)
                && secretStore.containsSecret(KEY_PREFIX_KEY_PW + id);
    }

    private static String normalizeId(String projectId) {
        String trimmed = projectId.trim();
        return trimmed.isEmpty() ? "default" : trimmed;
    }
}
