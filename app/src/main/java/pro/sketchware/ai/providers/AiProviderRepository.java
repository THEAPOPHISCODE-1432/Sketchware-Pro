package pro.sketchware.ai.providers;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import pro.sketchware.ai.auth.OAuthPkceUtil;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.ai.security.KeystoreSecretStore;
import pro.sketchware.ai.security.LogRedactor;
import pro.sketchware.ai.security.SecretStore;
import pro.sketchware.ai.security.SecureCredentialStore;

/**
 * Persists AI provider configurations and studio settings while keeping credentials
 * strictly isolated inside {@link SecretStore}.
 */
public final class AiProviderRepository {

    public interface ConfigStorage {
        @Nullable
        String readString(@NonNull String key);

        void writeString(@NonNull String key, @NonNull String value);
    }

    public static final class SharedPrefsConfigStorage implements ConfigStorage {
        private static final String PREFS_NAME = "ai_studio_config";
        private final SharedPreferences prefs;

        public SharedPrefsConfigStorage(@NonNull Context context) {
            this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        }

        @Override
        @Nullable
        public String readString(@NonNull String key) {
            return prefs.getString(key, null);
        }

        @Override
        public void writeString(@NonNull String key, @NonNull String value) {
            prefs.edit().putString(key, value).apply();
        }
    }

    private static final String KEY_PROVIDERS_JSON = "providers_json";
    private static final String KEY_SETTINGS_JSON = "studio_settings_json";
    private static final String API_KEY_PREFIX = "provider_api_key:";
    private static final String HEADER_SECRET_PREFIX = "provider_header:";
    private static final Type PROVIDERS_LIST_TYPE = new TypeToken<List<AiProviderConfig>>() {
    }.getType();

    private final ConfigStorage configStorage;
    private final SecretStore secretStore;
    private final Gson gson = new Gson();
    private final Object lock = new Object();

    public AiProviderRepository(@NonNull Context context) {
        this(new SharedPrefsConfigStorage(context), new KeystoreSecretStore(context));
    }

    public AiProviderRepository(@NonNull ConfigStorage configStorage, @NonNull SecretStore secretStore) {
        this.configStorage = configStorage;
        this.secretStore = secretStore;
    }

    public List<AiProviderConfig> listProviders() {
        synchronized (lock) {
            String raw = configStorage.readString(KEY_PROVIDERS_JSON);
            if (raw == null || raw.trim().isEmpty()) {
                return Collections.emptyList();
            }
            try {
                List<AiProviderConfig> parsed = gson.fromJson(raw, PROVIDERS_LIST_TYPE);
                return parsed != null ? new ArrayList<>(parsed) : Collections.emptyList();
            } catch (RuntimeException e) {
                return Collections.emptyList();
            }
        }
    }

    @Nullable
    public AiProviderConfig getProvider(@Nullable String providerId) {
        if (providerId == null || providerId.trim().isEmpty()) {
            return null;
        }
        for (AiProviderConfig provider : listProviders()) {
            if (providerId.equals(provider.getId())) {
                return provider;
            }
        }
        return null;
    }

    @Nullable
    public AiProviderConfig getActiveProvider() {
        AiStudioSettings settings = getSettings();
        AiProviderConfig active = getProvider(settings.getActiveProviderId());
        if (active != null) {
            return active;
        }
        List<AiProviderConfig> all = listProviders();
        return all.isEmpty() ? null : all.get(0);
    }

    public AiProviderConfig saveProvider(@NonNull AiProviderConfig input,
                                         @Nullable String newApiKey,
                                         boolean clearExistingApiKey,
                                         @Nullable Map<String, String> customHeaders) {
        validateProvider(input, customHeaders);
        List<String> headerNames = customHeaders == null
                ? new ArrayList<>(input.getCustomHeaderNames())
                : new ArrayList<>(customHeaders.keySet());
        AiProviderConfig sanitized = input.toBuilder()
                .baseUrl(EndpointValidator.validateBaseUrl(input.getBaseUrl(), input.isAllowLocalCleartext()))
                .customHeaderNames(headerNames)
                .updatedAtMs(System.currentTimeMillis())
                .build();

        synchronized (lock) {
            List<AiProviderConfig> current = new ArrayList<>(listProviders());
            int existingIdx = -1;
            for (int i = 0; i < current.size(); i++) {
                if (sanitized.getId().equals(current.get(i).getId())) {
                    existingIdx = i;
                    break;
                }
            }

            if (clearExistingApiKey) {
                secretStore.removeSecret(apiKeyKey(sanitized.getId()));
            } else if (newApiKey != null && !newApiKey.trim().isEmpty()) {
                secretStore.putSecret(apiKeyKey(sanitized.getId()), newApiKey.trim());
            }

            if (customHeaders != null) {
                secretStore.removeSecretsByPrefix(headerPrefix(sanitized.getId()));
                for (Map.Entry<String, String> entry : customHeaders.entrySet()) {
                    secretStore.putSecret(headerKey(sanitized.getId(), entry.getKey()), entry.getValue());
                }
            }

            if (existingIdx >= 0) {
                current.set(existingIdx, sanitized);
            } else {
                current.add(sanitized);
            }
            configStorage.writeString(KEY_PROVIDERS_JSON, gson.toJson(current));

            AiStudioSettings settings = getSettings();
            if (settings.getActiveProviderId().isEmpty()) {
                saveSettings(settings.toBuilder().activeProviderId(sanitized.getId()).build());
            }
            return sanitized;
        }
    }

    public void deleteProvider(@NonNull String providerId) {
        synchronized (lock) {
            List<AiProviderConfig> updated = new ArrayList<>();
            for (AiProviderConfig provider : listProviders()) {
                if (!providerId.equals(provider.getId())) {
                    updated.add(provider);
                }
            }
            configStorage.writeString(KEY_PROVIDERS_JSON, gson.toJson(updated));
            new SecureCredentialStore(secretStore).clearAllCredentials(providerId);

            AiStudioSettings settings = getSettings();
            if (providerId.equals(settings.getActiveProviderId())) {
                String fallbackId = updated.isEmpty() ? "" : updated.get(0).getId();
                saveSettings(settings.toBuilder().activeProviderId(fallbackId).build());
            }
        }
    }

    public void setActiveProvider(@NonNull String providerId) {
        synchronized (lock) {
            if (getProvider(providerId) == null) {
                throw new IllegalArgumentException("Unknown provider id: " + providerId);
            }
            AiStudioSettings current = getSettings();
            saveSettings(current.toBuilder().activeProviderId(providerId).build());
        }
    }

    @Nullable
    public String getApiKey(@NonNull String providerId) {
        return secretStore.getSecret(apiKeyKey(providerId));
    }

    public boolean hasApiKey(@NonNull String providerId) {
        return secretStore.containsSecret(apiKeyKey(providerId));
    }

    public String getMaskedApiKey(@NonNull String providerId) {
        String key = getApiKey(providerId);
        return key == null ? "" : LogRedactor.maskSecret(key);
    }

    public Map<String, String> getCustomHeaders(@NonNull AiProviderConfig provider) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (String name : provider.getCustomHeaderNames()) {
            String value = secretStore.getSecret(headerKey(provider.getId(), name));
            if (value != null) {
                headers.put(name, value);
            }
        }
        return headers;
    }

    public AiStudioSettings getSettings() {
        synchronized (lock) {
            String raw = configStorage.readString(KEY_SETTINGS_JSON);
            if (raw == null || raw.trim().isEmpty()) {
                return AiStudioSettings.defaults();
            }
            try {
                AiStudioSettings parsed = gson.fromJson(raw, AiStudioSettings.class);
                return parsed != null ? parsed : AiStudioSettings.defaults();
            } catch (RuntimeException e) {
                return AiStudioSettings.defaults();
            }
        }
    }

    public void saveSettings(@NonNull AiStudioSettings settings) {
        if (settings.getDefaultTemperature() < 0.0 || settings.getDefaultTemperature() > 2.0) {
            throw new IllegalArgumentException("Temperature must be between 0.0 and 2.0");
        }
        if (settings.getDefaultMaxTokens() < 1 || settings.getDefaultMaxTokens() > 200_000) {
            throw new IllegalArgumentException("Max tokens must be between 1 and 200000");
        }
        if (settings.getDefaultTimeoutSeconds() < 5 || settings.getDefaultTimeoutSeconds() > 600) {
            throw new IllegalArgumentException("Timeout must be between 5 and 600 seconds");
        }
        synchronized (lock) {
            configStorage.writeString(KEY_SETTINGS_JSON, gson.toJson(settings));
        }
    }

    public static void validateProvider(@NonNull AiProviderConfig config,
                                        @Nullable Map<String, String> customHeaders) {
        if (config.getName().isEmpty()) {
            throw new IllegalArgumentException("Provider name is required");
        }
        String sanitizedChatPath = config.getChatCompletionsPath().replace("{model}", "model");
        EndpointValidator.resolveEndpointUrl(config.getBaseUrl(), sanitizedChatPath, config.isAllowLocalCleartext());
        if (!config.getModelsPath().isEmpty()) {
            String sanitizedModelsPath = config.getModelsPath().replace("{model}", "model");
            EndpointValidator.resolveEndpointUrl(config.getBaseUrl(), sanitizedModelsPath, config.isAllowLocalCleartext());
        }
        if (config.getAuthMethod() == ProviderAuthMethod.OAUTH2_PKCE && !config.getOauthRedirectUri().isEmpty()) {
            if (!OAuthPkceUtil.isValidRedirectUri(config.getOauthRedirectUri())) {
                throw new IllegalArgumentException("Invalid OAuth redirect URI");
            }
        }
        if (!config.getOauthAuthorizeUrl().isEmpty()) {
            EndpointValidator.resolveEndpointUrl(config.getOauthAuthorizeUrl(), "", config.isAllowLocalCleartext());
        }
        if (!config.getOauthTokenUrl().isEmpty()) {
            EndpointValidator.resolveEndpointUrl(config.getOauthTokenUrl(), "", config.isAllowLocalCleartext());
        }
        if (config.getAuthType() != AuthType.NONE) {
            EndpointValidator.validateHeaderName(config.getAuthHeaderName());
        }
        if (config.getTemperature() < 0.0 || config.getTemperature() > 2.0) {
            throw new IllegalArgumentException("Temperature must be between 0.0 and 2.0");
        }
        if (config.getMaxTokens() < 1 || config.getMaxTokens() > 200_000) {
            throw new IllegalArgumentException("Max tokens must be between 1 and 200000");
        }
        if (config.getTimeoutSeconds() < 5 || config.getTimeoutSeconds() > 600) {
            throw new IllegalArgumentException("Timeout must be between 5 and 600 seconds");
        }
        EndpointValidator.validateHeaders(customHeaders);
    }

    private static String apiKeyKey(String providerId) {
        return API_KEY_PREFIX + providerId;
    }

    private static String headerPrefix(String providerId) {
        return HEADER_SECRET_PREFIX + providerId + ":";
    }

    private static String headerKey(String providerId, String headerName) {
        return headerPrefix(providerId) + headerName;
    }
}
