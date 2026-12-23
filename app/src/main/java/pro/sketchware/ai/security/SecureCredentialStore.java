package pro.sketchware.ai.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Structured Android Keystore backed credential store isolating API keys, custom secret headers,
 * and OAuth 2.0 access/refresh tokens away from plaintext preferences.
 */
public final class SecureCredentialStore {

    private static final String API_KEY_PREFIX = "provider_api_key:";
    private static final String HEADER_SECRET_PREFIX = "provider_header:";
    private static final String OAUTH_ACCESS_PREFIX = "provider_oauth_access:";
    private static final String OAUTH_REFRESH_PREFIX = "provider_oauth_refresh:";
    private static final String OAUTH_EXPIRES_AT_PREFIX = "provider_oauth_expires_at:";
    private static final String OAUTH_TOKEN_TYPE_PREFIX = "provider_oauth_type:";
    private static final String BRIDGE_HOST_SECRET_KEY = "antigem_bridge_host_token";

    private final SecretStore backingStore;

    public SecureCredentialStore(@NonNull SecretStore backingStore) {
        this.backingStore = backingStore;
    }

    public SecretStore getBackingStore() {
        return backingStore;
    }

    public void saveApiKey(@NonNull String providerId, @NonNull String apiKey) {
        if (apiKey.trim().isEmpty()) {
            removeApiKey(providerId);
        } else {
            backingStore.putSecret(API_KEY_PREFIX + providerId, apiKey.trim());
        }
    }

    @Nullable
    public String getApiKey(@NonNull String providerId) {
        return backingStore.getSecret(API_KEY_PREFIX + providerId);
    }

    public boolean hasApiKey(@NonNull String providerId) {
        return backingStore.containsSecret(API_KEY_PREFIX + providerId);
    }

    public void removeApiKey(@NonNull String providerId) {
        backingStore.removeSecret(API_KEY_PREFIX + providerId);
    }

    public void saveCustomHeaders(@NonNull String providerId, @Nullable Map<String, String> customHeaders) {
        backingStore.removeSecretsByPrefix(headerPrefix(providerId));
        if (customHeaders == null) return;
        for (Map.Entry<String, String> entry : customHeaders.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                backingStore.putSecret(headerPrefix(providerId) + entry.getKey(), entry.getValue());
            }
        }
    }

    public Map<String, String> getCustomHeaders(@NonNull String providerId, @Nullable List<String> headerNames) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (headerNames == null) return headers;
        for (String name : headerNames) {
            String value = backingStore.getSecret(headerPrefix(providerId) + name);
            if (value != null) {
                headers.put(name, value);
            }
        }
        return headers;
    }

    public void saveOAuthTokens(@NonNull String providerId,
                                @NonNull String accessToken,
                                @Nullable String refreshToken,
                                @Nullable String tokenType,
                                long expiresAtEpochMs) {
        backingStore.putSecret(OAUTH_ACCESS_PREFIX + providerId, accessToken.trim());
        if (refreshToken != null && !refreshToken.trim().isEmpty()) {
            backingStore.putSecret(OAUTH_REFRESH_PREFIX + providerId, refreshToken.trim());
        }
        if (tokenType != null && !tokenType.trim().isEmpty()) {
            backingStore.putSecret(OAUTH_TOKEN_TYPE_PREFIX + providerId, tokenType.trim());
        }
        if (expiresAtEpochMs > 0L) {
            backingStore.putSecret(OAUTH_EXPIRES_AT_PREFIX + providerId, String.valueOf(expiresAtEpochMs));
        } else {
            backingStore.removeSecret(OAUTH_EXPIRES_AT_PREFIX + providerId);
        }
    }

    @Nullable
    public String getOAuthAccessToken(@NonNull String providerId) {
        return backingStore.getSecret(OAUTH_ACCESS_PREFIX + providerId);
    }

    @Nullable
    public String getOAuthRefreshToken(@NonNull String providerId) {
        return backingStore.getSecret(OAUTH_REFRESH_PREFIX + providerId);
    }

    public boolean hasOAuthRefreshToken(@NonNull String providerId) {
        String rt = getOAuthRefreshToken(providerId);
        return rt != null && !rt.trim().isEmpty();
    }

    public long getOAuthExpiresAtMs(@NonNull String providerId) {
        String raw = backingStore.getSecret(OAUTH_EXPIRES_AT_PREFIX + providerId);
        if (raw == null || raw.trim().isEmpty()) {
            return 0L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    public boolean isOAuthAccessTokenExpired(@NonNull String providerId, long safetyWindowMs) {
        long expiresAt = getOAuthExpiresAtMs(providerId);
        if (expiresAt <= 0L) {
            return false;
        }
        return System.currentTimeMillis() + Math.max(0L, safetyWindowMs) >= expiresAt;
    }

    /**
     * Resolves whichever primary credential is active for the provider (OAuth access token or API key).
     */
    @Nullable
    public String getEffectiveAccessSecret(@NonNull String providerId) {
        String oauthToken = getOAuthAccessToken(providerId);
        if (oauthToken != null && !oauthToken.trim().isEmpty()) {
            return oauthToken.trim();
        }
        return getApiKey(providerId);
    }

    public boolean hasAnyCredential(@NonNull String providerId) {
        String eff = getEffectiveAccessSecret(providerId);
        return eff != null && !eff.trim().isEmpty();
    }

    public String getMaskedCredential(@NonNull String providerId) {
        String secret = getEffectiveAccessSecret(providerId);
        return secret == null ? "" : LogRedactor.maskSecret(secret);
    }

    public List<String> collectRedactionSecrets(@NonNull String providerId, @Nullable Map<String, String> customHeaders) {
        List<String> list = new ArrayList<>();
        String apiKey = getApiKey(providerId);
        String access = getOAuthAccessToken(providerId);
        String refresh = getOAuthRefreshToken(providerId);
        if (apiKey != null && !apiKey.isEmpty()) list.add(apiKey);
        if (access != null && !access.isEmpty()) list.add(access);
        if (refresh != null && !refresh.isEmpty()) list.add(refresh);
        if (customHeaders != null) {
            list.addAll(customHeaders.values());
        }
        return list;
    }

    public void clearOAuthTokens(@NonNull String providerId) {
        backingStore.removeSecret(OAUTH_ACCESS_PREFIX + providerId);
        backingStore.removeSecret(OAUTH_REFRESH_PREFIX + providerId);
        backingStore.removeSecret(OAUTH_EXPIRES_AT_PREFIX + providerId);
        backingStore.removeSecret(OAUTH_TOKEN_TYPE_PREFIX + providerId);
    }

    public void clearAllCredentials(@NonNull String providerId) {
        removeApiKey(providerId);
        backingStore.removeSecretsByPrefix(headerPrefix(providerId));
        clearOAuthTokens(providerId);
    }

    public void saveBridgeToken(@Nullable String token) {
        if (token == null || token.trim().isEmpty()) {
            backingStore.removeSecret(BRIDGE_HOST_SECRET_KEY);
        } else {
            backingStore.putSecret(BRIDGE_HOST_SECRET_KEY, token.trim());
        }
    }

    @Nullable
    public String getBridgeToken() {
        return backingStore.getSecret(BRIDGE_HOST_SECRET_KEY);
    }

    private static String headerPrefix(String providerId) {
        return HEADER_SECRET_PREFIX + providerId + ":";
    }
}
