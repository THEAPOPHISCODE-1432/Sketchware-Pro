package pro.sketchware.ai.auth;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.Map;

import pro.sketchware.ai.model.AccountSession;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderConnectionStatus;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.ai.security.KeystoreSecretStore;
import pro.sketchware.ai.security.LogRedactor;
import pro.sketchware.ai.security.SecureCredentialStore;

/**
 * Coordinates official authentication lifecycles (API key, OAuth 2.0 PKCE, GitHub Device Flow),
 * automatic OAuth token refresh, session metadata, and clean credential disconnection.
 */
public final class AuthenticationManager {

    private static final String KEY_SESSIONS_MAP = "ai_account_sessions_json";
    private static final long TOKEN_REFRESH_WINDOW_MS = 120_000L;
    private static final Type SESSIONS_MAP_TYPE = new TypeToken<Map<String, AccountSession>>() {
    }.getType();

    public static final class AuthFlowOutcome {
        private final boolean success;
        private final boolean cancelled;
        private final boolean expired;
        @Nullable
        private final AiProviderConfig savedConfig;
        @Nullable
        private final AccountSession session;
        private final String message;

        public AuthFlowOutcome(boolean success,
                               boolean cancelled,
                               boolean expired,
                               @Nullable AiProviderConfig savedConfig,
                               @Nullable AccountSession session,
                               @NonNull String message) {
            this.success = success;
            this.cancelled = cancelled;
            this.expired = expired;
            this.savedConfig = savedConfig;
            this.session = session;
            this.message = message;
        }

        public boolean isSuccess() {
            return success;
        }

        public boolean isCancelled() {
            return cancelled;
        }

        public boolean isExpired() {
            return expired;
        }

        @Nullable
        public AiProviderConfig getSavedConfig() {
            return savedConfig;
        }

        @Nullable
        public AccountSession getSession() {
            return session;
        }

        @NonNull
        public String getMessage() {
            return message;
        }
    }

    public static final class TokenResolution {
        private final boolean available;
        private final boolean refreshed;
        private final boolean expired;
        @Nullable
        private final String secret;
        private final String errorMessage;

        public TokenResolution(boolean available,
                               boolean refreshed,
                               boolean expired,
                               @Nullable String secret,
                               @NonNull String errorMessage) {
            this.available = available;
            this.refreshed = refreshed;
            this.expired = expired;
            this.secret = secret;
            this.errorMessage = errorMessage;
        }

        public boolean isAvailable() {
            return available;
        }

        public boolean isRefreshed() {
            return refreshed;
        }

        public boolean isExpired() {
            return expired;
        }

        @Nullable
        public String getSecret() {
            return secret;
        }

        @NonNull
        public String getErrorMessage() {
            return errorMessage;
        }
    }

    private final AiProviderRepository providerRepository;
    private final SecureCredentialStore credentialStore;
    private final AiProviderRepository.ConfigStorage configStorage;
    private final OAuthManager oauthManager;
    private final Gson gson = new Gson();
    private final Object sessionLock = new Object();

    public AuthenticationManager(@NonNull Context context) {
        this(
                new AiProviderRepository(context),
                new SecureCredentialStore(new KeystoreSecretStore(context)),
                new AiProviderRepository.SharedPrefsConfigStorage(context),
                new OAuthManager()
        );
    }

    public AuthenticationManager(@NonNull AiProviderRepository providerRepository,
                                 @NonNull SecureCredentialStore credentialStore,
                                 @NonNull AiProviderRepository.ConfigStorage configStorage,
                                 @NonNull OAuthManager oauthManager) {
        this.providerRepository = providerRepository;
        this.credentialStore = credentialStore;
        this.configStorage = configStorage;
        this.oauthManager = oauthManager;
    }

    @NonNull
    public AccountSession getSession(@NonNull String providerId) {
        synchronized (sessionLock) {
            Map<String, AccountSession> map = loadSessions();
            AccountSession existing = map.get(providerId);
            if (existing != null) {
                return existing;
            }
            AiProviderConfig cfg = providerRepository.getProvider(providerId);
            boolean hasCred = credentialStore.hasAnyCredential(providerId);
            ProviderConnectionStatus status;
            if (cfg != null && cfg.getAuthMethod() == ProviderAuthMethod.NONE) {
                status = ProviderConnectionStatus.CONNECTED;
            } else if (hasCred) {
                status = credentialStore.isOAuthAccessTokenExpired(providerId, 0L)
                        ? ProviderConnectionStatus.EXPIRED
                        : ProviderConnectionStatus.CONNECTED;
            } else {
                status = ProviderConnectionStatus.AUTH_REQUIRED;
            }
            return new AccountSession.Builder()
                    .providerId(providerId)
                    .accountIdentifier(cfg != null ? cfg.getAccountLabel() : "")
                    .authMethod(cfg != null ? cfg.getAuthMethod() : ProviderAuthMethod.API_KEY)
                    .status(status)
                    .build();
        }
    }

    public void saveSession(@NonNull AccountSession session) {
        synchronized (sessionLock) {
            Map<String, AccountSession> map = loadSessions();
            map.put(session.getProviderId(), session);
            configStorage.writeString(KEY_SESSIONS_MAP, gson.toJson(map));
        }
    }

    public void removeSession(@NonNull String providerId) {
        synchronized (sessionLock) {
            Map<String, AccountSession> map = loadSessions();
            map.remove(providerId);
            configStorage.writeString(KEY_SESSIONS_MAP, gson.toJson(map));
        }
    }

    public AiProviderConfig connectApiKeyAccount(@NonNull AiProviderConfig config,
                                                 @Nullable String apiKeyOrSecret,
                                                 boolean clearExistingKey,
                                                 @Nullable Map<String, String> customHeaders,
                                                 @Nullable String accountIdentifier) {
        AiProviderConfig updatedConfig = config.toBuilder()
                .accountLabel(accountIdentifier != null ? accountIdentifier : config.getAccountLabel())
                .build();
        AiProviderConfig saved = providerRepository.saveProvider(
                updatedConfig, apiKeyOrSecret, clearExistingKey, customHeaders);

        boolean hasSecret = credentialStore.hasAnyCredential(saved.getId())
                || saved.getAuthMethod() == ProviderAuthMethod.NONE;
        AccountSession session = getSession(saved.getId()).toBuilder()
                .providerId(saved.getId())
                .accountIdentifier(saved.getAccountLabel())
                .authMethod(saved.getAuthMethod())
                .status(hasSecret ? ProviderConnectionStatus.CONNECTED : ProviderConnectionStatus.AUTH_REQUIRED)
                .statusMessage(hasSecret ? "Credentials encrypted in Android Keystore" : "Missing API credentials")
                .lastVerifiedAtMs(hasSecret ? System.currentTimeMillis() : 0L)
                .build();
        saveSession(session);
        return saved;
    }

    /**
     * Prepares a Google OAuth 2.0 Authorization Code + PKCE transaction URL and persists
     * ephemeral verification state safely on device.
     */
    public String buildPkceAuthorizationUrl(@NonNull Context context,
                                            @NonNull AiProviderConfig draftConfig) {
        boolean isGitLab = draftConfig.getProviderType() == ProviderType.GITLAB;
        String defaultAuth = isGitLab
                ? OAuthManager.gitlabAuthorizeUrl(draftConfig.getBaseUrl())
                : OAuthManager.GOOGLE_AUTH_URL;
        String defaultToken = isGitLab
                ? OAuthManager.gitlabTokenUrl(draftConfig.getBaseUrl())
                : OAuthManager.GOOGLE_TOKEN_URL;
        String defaultScopes = isGitLab
                ? OAuthManager.GITLAB_DEFAULT_SCOPES
                : OAuthManager.GOOGLE_DEFAULT_SCOPES;

        String authEndpoint = draftConfig.getOauthAuthorizeUrl().isEmpty()
                ? defaultAuth
                : draftConfig.getOauthAuthorizeUrl();
        String redirectUri = draftConfig.getOauthRedirectUri().isEmpty()
                ? OAuthPkceUtil.DEFAULT_REDIRECT_URI
                : draftConfig.getOauthRedirectUri();
        String scopes = draftConfig.getOauthScopes().isEmpty()
                ? defaultScopes
                : draftConfig.getOauthScopes();
        String verifier = OAuthPkceUtil.generateCodeVerifier();
        String challenge = OAuthPkceUtil.computeS256Challenge(verifier);
        String state = OAuthPkceUtil.generateState();

        Map<String, String> extra = new LinkedHashMap<>();
        if (!isGitLab) {
            extra.put("access_type", "offline");
            extra.put("prompt", "consent");
        }

        String url = OAuthPkceUtil.buildAuthorizationUrl(
                authEndpoint,
                draftConfig.getOauthClientId(),
                redirectUri,
                scopes,
                state,
                challenge,
                extra,
                draftConfig.isAllowLocalCleartext()
        );

        AiProviderConfig normalizedDraft = draftConfig.toBuilder()
                .authMethod(ProviderAuthMethod.OAUTH2_PKCE)
                .authType(AuthType.BEARER_TOKEN)
                .oauthAuthorizeUrl(authEndpoint)
                .oauthTokenUrl(draftConfig.getOauthTokenUrl().isEmpty()
                        ? defaultToken
                        : draftConfig.getOauthTokenUrl())
                .oauthRedirectUri(redirectUri)
                .oauthScopes(scopes)
                .build();

        OAuthCallbackDispatcher.savePendingTransaction(
                context,
                new OAuthCallbackDispatcher.PendingTransaction(
                        normalizedDraft, state, verifier, redirectUri, System.currentTimeMillis()));
        return url;
    }

    public AuthFlowOutcome completePkceCallback(@NonNull AiProviderConfig draftConfig,
                                                @NonNull String callbackUri,
                                                @NonNull String expectedState,
                                                @NonNull String codeVerifier,
                                                @Nullable String userInfoUrl) {
        String redirectUri = draftConfig.getOauthRedirectUri().isEmpty()
                ? OAuthPkceUtil.DEFAULT_REDIRECT_URI
                : draftConfig.getOauthRedirectUri();
        OAuthPkceUtil.CallbackParseResult parsed = OAuthPkceUtil.parseCallback(
                callbackUri, expectedState, redirectUri);
        if (!parsed.isSuccess()) {
            boolean cancelled = parsed.getStatus() == OAuthPkceUtil.CallbackParseResult.Status.CANCELLED;
            return new AuthFlowOutcome(false, cancelled, false, null, null,
                    parsed.getErrorDescription());
        }

        boolean isGitLab = draftConfig.getProviderType() == ProviderType.GITLAB;
        String defaultToken = isGitLab
                ? OAuthManager.gitlabTokenUrl(draftConfig.getBaseUrl())
                : OAuthManager.GOOGLE_TOKEN_URL;
        String tokenUrl = draftConfig.getOauthTokenUrl().isEmpty()
                ? defaultToken
                : draftConfig.getOauthTokenUrl();
        OAuthManager.TokenResult tokenRes = oauthManager.exchangeAuthorizationCode(
                tokenUrl,
                draftConfig.getOauthClientId(),
                parsed.getCode(),
                redirectUri,
                codeVerifier,
                draftConfig.isAllowLocalCleartext()
        );
        if (!tokenRes.isSuccess()) {
            return new AuthFlowOutcome(false, tokenRes.isCancelled(), tokenRes.isExpired(),
                    null, null,
                    tokenRes.getErrorDescription().isEmpty()
                            ? "OAuth token exchange failed"
                            : tokenRes.getErrorDescription());
        }

        OAuthManager.AccountProfile profile;
        if (isGitLab) {
            String glTarget = userInfoUrl != null ? userInfoUrl : draftConfig.getBaseUrl();
            profile = oauthManager.fetchGitLabUser(
                    glTarget, tokenRes.getAccessToken(), draftConfig.isAllowLocalCleartext());
        } else {
            String resolvedUserInfoUrl = userInfoUrl != null ? userInfoUrl : OAuthManager.GOOGLE_USERINFO_URL;
            profile = oauthManager.fetchGoogleUserInfo(
                    resolvedUserInfoUrl, tokenRes.getAccessToken(), draftConfig.isAllowLocalCleartext());
        }

        AiProviderConfig finalConfig = draftConfig.toBuilder()
                .authMethod(ProviderAuthMethod.OAUTH2_PKCE)
                .authType(AuthType.BEARER_TOKEN)
                .authHeaderName("Authorization")
                .oauthTokenUrl(tokenUrl)
                .oauthRedirectUri(redirectUri)
                .accountLabel(profile != null ? profile.getIdentifier() : draftConfig.getAccountLabel())
                .build();

        AiProviderConfig saved = providerRepository.saveProvider(finalConfig, null, false, null);
        long expiresAt = tokenRes.computeExpiresAtEpochMs();
        credentialStore.saveOAuthTokens(
                saved.getId(),
                tokenRes.getAccessToken(),
                tokenRes.getRefreshToken(),
                tokenRes.getTokenType(),
                expiresAt
        );

        AccountSession session = new AccountSession.Builder()
                .providerId(saved.getId())
                .accountIdentifier(profile != null ? profile.getIdentifier() : "")
                .accountDisplayName(profile != null ? profile.getDisplayName() : saved.getName())
                .authMethod(ProviderAuthMethod.OAUTH2_PKCE)
                .status(ProviderConnectionStatus.CONNECTED)
                .statusMessage("OAuth 2.0 PKCE connected")
                .tokenExpiresAtMs(expiresAt)
                .lastVerifiedAtMs(System.currentTimeMillis())
                .hasRefreshToken(!tokenRes.getRefreshToken().isEmpty())
                .scopes(tokenRes.getScope().isEmpty() ? saved.getOauthScopes() : tokenRes.getScope())
                .build();
        saveSession(session);
        return new AuthFlowOutcome(true, false, false, saved, session, "Connected via OAuth 2.0 PKCE");
    }

    public AuthFlowOutcome completeGitHubDeviceFlow(@NonNull AiProviderConfig draftConfig,
                                                    @NonNull OAuthManager.DeviceCodeResult deviceCode,
                                                    @Nullable String accessTokenUrl,
                                                    @Nullable String githubUserUrl,
                                                    @Nullable java.util.function.BooleanSupplier isCancelled) {
        String tokenEndpoint = accessTokenUrl != null && !accessTokenUrl.isEmpty()
                ? accessTokenUrl
                : OAuthManager.GITHUB_ACCESS_TOKEN_URL;
        String userEndpoint = githubUserUrl != null && !githubUserUrl.isEmpty()
                ? githubUserUrl
                : OAuthManager.GITHUB_USER_URL;

        OAuthManager.TokenResult tokenRes = oauthManager.pollGitHubDeviceToken(
                tokenEndpoint,
                draftConfig.getOauthClientId(),
                deviceCode.getDeviceCode(),
                deviceCode.getIntervalSeconds(),
                deviceCode.getExpiresInSeconds(),
                draftConfig.isAllowLocalCleartext(),
                isCancelled
        );
        if (!tokenRes.isSuccess()) {
            return new AuthFlowOutcome(false, tokenRes.isCancelled(), tokenRes.isExpired(),
                    null, null,
                    tokenRes.getErrorDescription().isEmpty()
                            ? "GitHub Device authorization did not complete"
                            : tokenRes.getErrorDescription());
        }

        OAuthManager.AccountProfile profile = oauthManager.fetchGitHubUser(
                userEndpoint, tokenRes.getAccessToken(), draftConfig.isAllowLocalCleartext());

        AiProviderConfig finalConfig = draftConfig.toBuilder()
                .providerType(ProviderType.GITHUB_COPILOT)
                .authMethod(ProviderAuthMethod.GITHUB_DEVICE_FLOW)
                .authType(AuthType.BEARER_TOKEN)
                .authHeaderName("Authorization")
                .oauthTokenUrl(tokenEndpoint)
                .accountLabel(profile != null ? profile.getIdentifier() : draftConfig.getAccountLabel())
                .build();
        AiProviderConfig saved = providerRepository.saveProvider(finalConfig, null, false, null);

        long expiresAt = tokenRes.computeExpiresAtEpochMs();
        credentialStore.saveOAuthTokens(
                saved.getId(),
                tokenRes.getAccessToken(),
                tokenRes.getRefreshToken(),
                tokenRes.getTokenType(),
                expiresAt
        );

        AccountSession session = new AccountSession.Builder()
                .providerId(saved.getId())
                .accountIdentifier(profile != null ? profile.getIdentifier() : "GitHub User")
                .accountDisplayName(profile != null ? profile.getDisplayName() : saved.getName())
                .authMethod(ProviderAuthMethod.GITHUB_DEVICE_FLOW)
                .status(ProviderConnectionStatus.CONNECTED)
                .statusMessage("Verified GitHub account (" + (profile != null ? profile.getIdentifier() : "OAuth") + ")")
                .tokenExpiresAtMs(expiresAt)
                .lastVerifiedAtMs(System.currentTimeMillis())
                .hasRefreshToken(!tokenRes.getRefreshToken().isEmpty())
                .scopes(tokenRes.getScope().isEmpty() ? saved.getOauthScopes() : tokenRes.getScope())
                .build();
        saveSession(session);
        return new AuthFlowOutcome(true, false, false, saved, session,
                "GitHub account verified via official Device Flow");
    }

    /**
     * Resolves a usable token/key for request execution, automatically refreshing OAuth 2.0 tokens
     * when approaching expiry and a refresh_token is stored.
     */
    public TokenResolution resolveAndRefreshCredential(@NonNull AiProviderConfig config) {
        if (config.getAuthMethod() == ProviderAuthMethod.NONE || !config.getAuthType().requiresSecret()) {
            return new TokenResolution(true, false, false, "", "");
        }

        if (config.getAuthMethod() == ProviderAuthMethod.OAUTH2_PKCE
                || config.getAuthMethod() == ProviderAuthMethod.GITHUB_DEVICE_FLOW) {
            String accessToken = credentialStore.getOAuthAccessToken(config.getId());
            if (accessToken == null || accessToken.trim().isEmpty()) {
                // Fall back to static key if user also saved one
                String fallbackKey = credentialStore.getApiKey(config.getId());
                if (fallbackKey != null && !fallbackKey.isEmpty()) {
                    return new TokenResolution(true, false, false, fallbackKey, "");
                }
                return new TokenResolution(false, false, false, null,
                        "No OAuth access token saved. Please connect your account.");
            }
            if (credentialStore.isOAuthAccessTokenExpired(config.getId(), TOKEN_REFRESH_WINDOW_MS)) {
                AuthFlowOutcome refreshed = refreshOAuthSession(config);
                if (!refreshed.isSuccess()) {
                    return new TokenResolution(false, false, true, null, refreshed.getMessage());
                }
                String newAccess = credentialStore.getOAuthAccessToken(config.getId());
                return new TokenResolution(newAccess != null && !newAccess.isEmpty(), true, false,
                        newAccess, newAccess != null ? "" : "Refreshed token empty");
            }
            return new TokenResolution(true, false, false, accessToken, "");
        }

        String apiKey = credentialStore.getEffectiveAccessSecret(config.getId());
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new TokenResolution(false, false, false, null,
                    "Missing API key or secret token for " + config.getName());
        }
        return new TokenResolution(true, false, false, apiKey, "");
    }

    public AuthFlowOutcome refreshOAuthSession(@NonNull AiProviderConfig config) {
        String refreshToken = credentialStore.getOAuthRefreshToken(config.getId());
        if (refreshToken == null || refreshToken.trim().isEmpty()) {
            markExpired(config.getId(), "Access token expired and no refresh token is available. Reconnect account.");
            return new AuthFlowOutcome(false, false, true, null, getSession(config.getId()),
                    "Access token expired and no refresh token is available. Please sign in again.");
        }
        if (config.getOauthClientId().trim().isEmpty()) {
            markExpired(config.getId(), "Missing OAuth Client ID for token refresh.");
            return new AuthFlowOutcome(false, false, true, null, getSession(config.getId()),
                    "Missing OAuth Client ID for token refresh.");
        }
        String tokenUrl = config.getOauthTokenUrl().isEmpty()
                ? OAuthManager.GOOGLE_TOKEN_URL
                : config.getOauthTokenUrl();

        OAuthManager.TokenResult res = oauthManager.refreshAccessToken(
                tokenUrl, config.getOauthClientId(), refreshToken, config.isAllowLocalCleartext());
        if (!res.isSuccess()) {
            markExpired(config.getId(), res.getErrorDescription());
            return new AuthFlowOutcome(false, res.isCancelled(), true, null, getSession(config.getId()),
                    res.getErrorDescription().isEmpty()
                            ? "Failed to refresh OAuth token. Please reconnect account."
                            : res.getErrorDescription());
        }

        long newExpiresAt = res.computeExpiresAtEpochMs();
        credentialStore.saveOAuthTokens(
                config.getId(),
                res.getAccessToken(),
                !res.getRefreshToken().isEmpty() ? res.getRefreshToken() : refreshToken,
                res.getTokenType(),
                newExpiresAt
        );
        AccountSession updated = getSession(config.getId()).toBuilder()
                .status(ProviderConnectionStatus.CONNECTED)
                .statusMessage("Authentication refreshed cleanly")
                .tokenExpiresAtMs(newExpiresAt)
                .lastVerifiedAtMs(System.currentTimeMillis())
                .build();
        saveSession(updated);
        return new AuthFlowOutcome(true, false, false, config, updated, "Authentication refreshed");
    }

    public void updateVerificationStatus(@NonNull String providerId,
                                         @NonNull ProviderConnectionStatus status,
                                         @NonNull String statusMessage) {
        AccountSession updated = getSession(providerId).toBuilder()
                .status(status)
                .statusMessage(LogRedactor.redact(statusMessage))
                .lastVerifiedAtMs(status == ProviderConnectionStatus.CONNECTED ? System.currentTimeMillis() : 0L)
                .build();
        saveSession(updated);
    }

    public void markExpired(@NonNull String providerId, @NonNull String reason) {
        updateVerificationStatus(providerId, ProviderConnectionStatus.EXPIRED, reason);
    }

    public void disconnectAccount(@NonNull String providerId, boolean removeProviderEntry) {
        AiProviderConfig existing = providerRepository.getProvider(providerId);
        String oauthAccess = credentialStore.getOAuthAccessToken(providerId);
        if (existing != null
                && oauthAccess != null
                && !oauthAccess.isEmpty()
                && (existing.getProviderType() == ProviderType.GOOGLE_GEMINI
                || existing.getProviderType() == ProviderType.GOOGLE_ANTIGRAVITY)) {
            oauthManager.revokeTokenBestEffort(OAuthManager.GOOGLE_REVOKE_URL, oauthAccess);
        }

        credentialStore.clearAllCredentials(providerId);
        if (removeProviderEntry) {
            removeSession(providerId);
            providerRepository.deleteProvider(providerId);
        } else {
            saveSession(getSession(providerId).toBuilder()
                    .status(ProviderConnectionStatus.DISCONNECTED)
                    .statusMessage("Disconnected and Keystore tokens cleared")
                    .tokenExpiresAtMs(0L)
                    .hasRefreshToken(false)
                    .build());
        }
    }

    public static void validateRedirectOrEndpoint(@NonNull String url, boolean allowLocalCleartext) {
        EndpointValidator.resolveEndpointUrl(url, "", allowLocalCleartext);
    }

    private Map<String, AccountSession> loadSessions() {
        String raw = configStorage.readString(KEY_SESSIONS_MAP);
        if (raw == null || raw.trim().isEmpty()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, AccountSession> parsed = gson.fromJson(raw, SESSIONS_MAP_TYPE);
            return parsed != null ? new LinkedHashMap<>(parsed) : new LinkedHashMap<>();
        } catch (RuntimeException e) {
            return new LinkedHashMap<>();
        }
    }
}
