package pro.sketchware.ai.auth;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.ai.security.LogRedactor;

/**
 * Official OAuth 2.0 Authorization Code + PKCE & GitHub Device Authorization Flow client.
 * Never disables TLS validation, never logs tokens, and never scrapes browser cookies.
 */
public final class OAuthManager {

    public static final String GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    public static final String GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token";
    public static final String GOOGLE_USERINFO_URL = "https://openidconnect.googleapis.com/v1/userinfo";
    public static final String GOOGLE_REVOKE_URL = "https://oauth2.googleapis.com/revoke";
    public static final String GOOGLE_DEFAULT_SCOPES =
            "openid email https://www.googleapis.com/auth/generative-language";

    public static final String GITHUB_DEVICE_CODE_URL = "https://github.com/login/device/code";
    public static final String GITHUB_ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token";
    public static final String GITHUB_USER_URL = "https://api.github.com/user";
    public static final String GITHUB_DEFAULT_SCOPES = "read:user";

    public static final String GITLAB_DEFAULT_BASE_URL = "https://gitlab.com";
    public static final String GITLAB_DEFAULT_SCOPES = "read_user api";

    public static String gitlabAuthorizeUrl(@NonNull String baseUrl) {
        String clean = baseUrl.trim().isEmpty() ? GITLAB_DEFAULT_BASE_URL : baseUrl.trim();
        return clean.endsWith("/") ? clean + "oauth/authorize" : clean + "/oauth/authorize";
    }

    public static String gitlabTokenUrl(@NonNull String baseUrl) {
        String clean = baseUrl.trim().isEmpty() ? GITLAB_DEFAULT_BASE_URL : baseUrl.trim();
        return clean.endsWith("/") ? clean + "oauth/token" : clean + "/oauth/token";
    }

    private static final String ACTION_CUSTOM_TABS_SERVICE =
            "android.support.customtabs.action.CustomTabsService";
    private static final String EXTRA_CUSTOM_TABS_SESSION =
            "android.support.customtabs.extra.SESSION";
    private static final String EXTRA_CUSTOM_TABS_TOOLBAR_COLOR =
            "android.support.customtabs.extra.TOOLBAR_COLOR";

    private final OkHttpClient httpClient;

    public static final class TokenResult {
        private final boolean success;
        private final boolean cancelled;
        private final boolean expired;
        private final String accessToken;
        private final String refreshToken;
        private final String tokenType;
        private final String scope;
        private final long expiresInSeconds;
        private final String error;
        private final String errorDescription;

        public TokenResult(boolean success,
                           boolean cancelled,
                           boolean expired,
                           String accessToken,
                           String refreshToken,
                           String tokenType,
                           String scope,
                           long expiresInSeconds,
                           String error,
                           String errorDescription) {
            this.success = success;
            this.cancelled = cancelled;
            this.expired = expired;
            this.accessToken = accessToken != null ? accessToken : "";
            this.refreshToken = refreshToken != null ? refreshToken : "";
            this.tokenType = tokenType != null ? tokenType : "Bearer";
            this.scope = scope != null ? scope : "";
            this.expiresInSeconds = expiresInSeconds;
            this.error = error != null ? error : "";
            this.errorDescription = errorDescription != null ? errorDescription : "";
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

        public String getAccessToken() {
            return accessToken;
        }

        public String getRefreshToken() {
            return refreshToken;
        }

        public String getTokenType() {
            return tokenType;
        }

        public String getScope() {
            return scope;
        }

        public long getExpiresInSeconds() {
            return expiresInSeconds;
        }

        public long computeExpiresAtEpochMs() {
            return expiresInSeconds > 0
                    ? System.currentTimeMillis() + (expiresInSeconds * 1000L)
                    : 0L;
        }

        public String getError() {
            return error;
        }

        public String getErrorDescription() {
            return errorDescription;
        }
    }

    public static final class DeviceCodeResult {
        private final boolean success;
        private final String deviceCode;
        private final String userCode;
        private final String verificationUri;
        private final String verificationUriComplete;
        private final int expiresInSeconds;
        private final int intervalSeconds;
        private final String errorMessage;

        public DeviceCodeResult(boolean success,
                                String deviceCode,
                                String userCode,
                                String verificationUri,
                                String verificationUriComplete,
                                int expiresInSeconds,
                                int intervalSeconds,
                                String errorMessage) {
            this.success = success;
            this.deviceCode = deviceCode != null ? deviceCode : "";
            this.userCode = userCode != null ? userCode : "";
            this.verificationUri = verificationUri != null ? verificationUri : "";
            this.verificationUriComplete = verificationUriComplete != null ? verificationUriComplete : "";
            this.expiresInSeconds = expiresInSeconds;
            this.intervalSeconds = Math.max(1, intervalSeconds);
            this.errorMessage = errorMessage != null ? errorMessage : "";
        }

        public boolean isSuccess() {
            return success;
        }

        public String getDeviceCode() {
            return deviceCode;
        }

        public String getUserCode() {
            return userCode;
        }

        public String getVerificationUri() {
            return verificationUri;
        }

        public String getVerificationUriComplete() {
            return verificationUriComplete;
        }

        public int getExpiresInSeconds() {
            return expiresInSeconds;
        }

        public int getIntervalSeconds() {
            return intervalSeconds;
        }

        public String getErrorMessage() {
            return errorMessage;
        }
    }

    public static final class AccountProfile {
        private final String identifier;
        private final String displayName;

        public AccountProfile(String identifier, String displayName) {
            this.identifier = identifier != null ? identifier : "";
            this.displayName = displayName != null ? displayName : "";
        }

        public String getIdentifier() {
            return identifier;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    public OAuthManager() {
        this(new OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .build());
    }

    public OAuthManager(@NonNull OkHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    /**
     * Launches HTTPS authorization URI in Chrome Custom Tabs when available, falling back cleanly
     * to Android's standard browser chooser if Custom Tabs is missing or restricted.
     */
    public static boolean launchCustomTabOrBrowser(@NonNull Context context, @NonNull String authorizationUrl) {
        try {
            String lower = authorizationUrl.trim().toLowerCase(java.util.Locale.ROOT);
            boolean allowLocal = lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost");
            EndpointValidator.resolveEndpointUrl(authorizationUrl, "", allowLocal);
            Uri uri = Uri.parse(authorizationUrl.trim());

            Intent customTabIntent = new Intent(Intent.ACTION_VIEW, uri);
            customTabIntent.addCategory(Intent.CATEGORY_BROWSABLE);
            if (!(context instanceof android.app.Activity)) {
                customTabIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            Bundle customTabsExtras = new Bundle();
            customTabsExtras.putBinder(EXTRA_CUSTOM_TABS_SESSION, null);
            customTabIntent.putExtras(customTabsExtras);
            customTabIntent.putExtra(EXTRA_CUSTOM_TABS_TOOLBAR_COLOR, 0xFF090E14);

            String customTabPkg = findCustomTabsPackage(context, uri);
            if (customTabPkg != null) {
                customTabIntent.setPackage(customTabPkg);
                try {
                    context.startActivity(customTabIntent);
                    return true;
                } catch (RuntimeException ignored) {
                    // Fall through to plain browser Intent without pinned package
                }
            }

            Intent fallbackIntent = new Intent(Intent.ACTION_VIEW, uri);
            fallbackIntent.addCategory(Intent.CATEGORY_BROWSABLE);
            if (!(context instanceof android.app.Activity)) {
                fallbackIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(fallbackIntent);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Nullable
    private static String findCustomTabsPackage(@NonNull Context context, @NonNull Uri uri) {
        PackageManager pm = context.getPackageManager();
        Intent viewIntent = new Intent(Intent.ACTION_VIEW, uri);
        List<ResolveInfo> resolved = pm.queryIntentActivities(viewIntent, 0);
        for (ResolveInfo info : resolved) {
            Intent serviceIntent = new Intent(ACTION_CUSTOM_TABS_SERVICE);
            serviceIntent.setPackage(info.activityInfo.packageName);
            if (pm.resolveService(serviceIntent, 0) != null) {
                return info.activityInfo.packageName;
            }
        }
        return null;
    }

    public TokenResult exchangeAuthorizationCode(@NonNull String tokenEndpoint,
                                                 @NonNull String clientId,
                                                 @NonNull String code,
                                                 @NonNull String redirectUri,
                                                 @NonNull String codeVerifier,
                                                 boolean allowLocalCleartext) {
        try {
            String validUrl = EndpointValidator.resolveEndpointUrl(tokenEndpoint, "", allowLocalCleartext);
            FormBody body = new FormBody.Builder()
                    .add("grant_type", "authorization_code")
                    .add("client_id", clientId.trim())
                    .add("code", code.trim())
                    .add("redirect_uri", redirectUri.trim())
                    .add("code_verifier", codeVerifier.trim())
                    .build();

            Request request = new Request.Builder()
                    .url(validUrl)
                    .header("Accept", "application/json")
                    .post(body)
                    .build();
            return executeTokenRequest(request, Collections.singletonList(codeVerifier));
        } catch (IllegalArgumentException | IOException e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return new TokenResult(false, false, false, "", "", "", "", 0L,
                    "network_error", LogRedactor.redact(msg));
        }
    }

    public TokenResult refreshAccessToken(@NonNull String tokenEndpoint,
                                          @NonNull String clientId,
                                          @NonNull String refreshToken,
                                          boolean allowLocalCleartext) {
        if (refreshToken.trim().isEmpty()) {
            return new TokenResult(false, false, true, "", "", "", "", 0L,
                    "missing_refresh_token", "No refresh token saved for this account");
        }
        try {
            String validUrl = EndpointValidator.resolveEndpointUrl(tokenEndpoint, "", allowLocalCleartext);
            FormBody body = new FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("client_id", clientId.trim())
                    .add("refresh_token", refreshToken.trim())
                    .build();

            Request request = new Request.Builder()
                    .url(validUrl)
                    .header("Accept", "application/json")
                    .post(body)
                    .build();
            return executeTokenRequest(request, Collections.singletonList(refreshToken));
        } catch (IllegalArgumentException | IOException e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return new TokenResult(false, false, false, "", "", "", "", 0L,
                    "refresh_error", LogRedactor.redact(msg, Collections.singletonList(refreshToken)));
        }
    }

    public DeviceCodeResult requestGitHubDeviceCode(@NonNull String deviceCodeEndpoint,
                                                    @NonNull String clientId,
                                                    @NonNull String scope,
                                                    boolean allowLocalCleartext) {
        try {
            if (clientId.trim().isEmpty()) {
                return new DeviceCodeResult(false, "", "", "", "", 0, 5,
                        "GitHub OAuth App Client ID is required");
            }
            String validUrl = EndpointValidator.resolveEndpointUrl(deviceCodeEndpoint, "", allowLocalCleartext);
            FormBody.Builder form = new FormBody.Builder()
                    .add("client_id", clientId.trim());
            if (!scope.trim().isEmpty()) {
                form.add("scope", scope.trim());
            }

            Request request = new Request.Builder()
                    .url(validUrl)
                    .header("Accept", "application/json")
                    .post(form.build())
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                String raw = response.body() != null ? response.body().string() : "";
                JsonObject obj = parseJsonObject(raw);
                if (!response.isSuccessful() || obj == null) {
                    String err = extractOAuthError(obj, raw);
                    return new DeviceCodeResult(false, "", "", "", "", 0, 5,
                            "GitHub device authorization failed (HTTP " + response.code() + "): " + err);
                }
                if (obj.has("error")) {
                    return new DeviceCodeResult(false, "", "", "", "", 0, 5,
                            extractOAuthError(obj, raw));
                }
                return new DeviceCodeResult(
                        true,
                        getJsonString(obj, "device_code"),
                        getJsonString(obj, "user_code"),
                        getJsonString(obj, "verification_uri"),
                        getJsonString(obj, "verification_uri_complete"),
                        getJsonInt(obj, "expires_in", 900),
                        getJsonInt(obj, "interval", 5),
                        ""
                );
            }
        } catch (IllegalArgumentException | IOException e) {
            return new DeviceCodeResult(false, "", "", "", "", 0, 5,
                    LogRedactor.redact(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
        }
    }

    public TokenResult pollGitHubDeviceToken(@NonNull String accessTokenEndpoint,
                                             @NonNull String clientId,
                                             @NonNull String deviceCode,
                                             int initialIntervalSeconds,
                                             int expiresInSeconds,
                                             boolean allowLocalCleartext,
                                             @Nullable BooleanSupplier isCancelled) {
        return pollGitHubDeviceToken(accessTokenEndpoint, clientId, deviceCode,
                initialIntervalSeconds, expiresInSeconds, allowLocalCleartext, isCancelled,
                sleepMs -> {
                    try {
                        Thread.sleep(sleepMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
    }

    interface Sleeper {
        void sleep(long millis);
    }

    TokenResult pollGitHubDeviceToken(@NonNull String accessTokenEndpoint,
                                      @NonNull String clientId,
                                      @NonNull String deviceCode,
                                      int initialIntervalSeconds,
                                      int expiresInSeconds,
                                      boolean allowLocalCleartext,
                                      @Nullable BooleanSupplier isCancelled,
                                      @NonNull Sleeper sleeper) {
        long intervalMs = Math.max(1000L, initialIntervalSeconds * 1000L);
        long deadlineMs = System.currentTimeMillis() + Math.max(5000L, expiresInSeconds * 1000L);

        try {
            String validUrl = EndpointValidator.resolveEndpointUrl(accessTokenEndpoint, "", allowLocalCleartext);
            while (System.currentTimeMillis() < deadlineMs) {
                if (isCancelled != null && isCancelled.getAsBoolean()) {
                    return new TokenResult(false, true, false, "", "", "", "", 0L,
                            "cancelled", "GitHub authentication cancelled");
                }

                FormBody body = new FormBody.Builder()
                        .add("client_id", clientId.trim())
                        .add("device_code", deviceCode.trim())
                        .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                        .build();

                Request request = new Request.Builder()
                        .url(validUrl)
                        .header("Accept", "application/json")
                        .post(body)
                        .build();

                try (Response response = httpClient.newCall(request).execute()) {
                    String raw = response.body() != null ? response.body().string() : "";
                    JsonObject obj = parseJsonObject(raw);
                    if (obj != null && obj.has("access_token") && !getJsonString(obj, "access_token").isEmpty()) {
                        return tokenResultFromJson(obj);
                    }
                    String err = obj != null ? getJsonString(obj, "error") : "";
                    if ("authorization_pending".equals(err)) {
                        sleeper.sleep(intervalMs);
                        continue;
                    }
                    if ("slow_down".equals(err)) {
                        intervalMs += 5000L;
                        sleeper.sleep(intervalMs);
                        continue;
                    }
                    if ("expired_token".equals(err)) {
                        return new TokenResult(false, false, true, "", "", "", "", 0L,
                                "expired_token", "GitHub device code expired. Request a new code.");
                    }
                    if ("access_denied".equals(err)) {
                        return new TokenResult(false, true, false, "", "", "", "", 0L,
                                "access_denied", "GitHub authorization denied by the user.");
                    }
                    String msg = extractOAuthError(obj, raw);
                    return new TokenResult(false, false, false, "", "", "", "", 0L,
                            err.isEmpty() ? "device_poll_error" : err, msg);
                }
            }
            return new TokenResult(false, false, true, "", "", "", "", 0L,
                    "expired_token", "Timed out waiting for GitHub device verification");
        } catch (IllegalArgumentException | IOException e) {
            return new TokenResult(false, false, false, "", "", "", "", 0L,
                    "network_error", LogRedactor.redact(
                            e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
        }
    }

    @Nullable
    public AccountProfile fetchGoogleUserInfo(@NonNull String userInfoUrl,
                                              @NonNull String accessToken,
                                              boolean allowLocalCleartext) {
        try {
            String validUrl = EndpointValidator.resolveEndpointUrl(userInfoUrl, "", allowLocalCleartext);
            Request req = new Request.Builder()
                    .url(validUrl)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/json")
                    .get()
                    .build();
            try (Response resp = httpClient.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    return null;
                }
                JsonObject obj = parseJsonObject(resp.body().string());
                if (obj == null) return null;
                String email = getJsonString(obj, "email");
                String name = getJsonString(obj, "name");
                String sub = getJsonString(obj, "sub");
                String id = !email.isEmpty() ? email : sub;
                return id.isEmpty() ? null : new AccountProfile(id, !name.isEmpty() ? name : id);
            }
        } catch (IllegalArgumentException | IOException e) {
            return null;
        }
    }

    @Nullable
    public AccountProfile fetchGitHubUser(@NonNull String userUrl,
                                          @NonNull String accessToken,
                                          boolean allowLocalCleartext) {
        try {
            String validUrl = EndpointValidator.resolveEndpointUrl(userUrl, "", allowLocalCleartext);
            Request req = new Request.Builder()
                    .url(validUrl)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "Sketchware-Pro-AI-Studio")
                    .get()
                    .build();
            try (Response resp = httpClient.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    return null;
                }
                JsonObject obj = parseJsonObject(resp.body().string());
                if (obj == null) return null;
                String login = getJsonString(obj, "login");
                String name = getJsonString(obj, "name");
                String handle = !login.isEmpty() ? "@" + login : "";
                return handle.isEmpty() ? null : new AccountProfile(handle, !name.isEmpty() ? name : handle);
            }
        } catch (IllegalArgumentException | IOException e) {
            return null;
        }
    }

    @Nullable
    public AccountProfile fetchGitLabUser(@NonNull String baseOrUserUrl,
                                          @NonNull String accessToken,
                                          boolean allowLocalCleartext) {
        try {
            String target = baseOrUserUrl.contains("/api/v4/user")
                    ? baseOrUserUrl
                    : EndpointValidator.resolveEndpointUrl(
                    baseOrUserUrl.trim().isEmpty() ? GITLAB_DEFAULT_BASE_URL : baseOrUserUrl,
                    "api/v4/user", allowLocalCleartext);
            String validUrl = EndpointValidator.resolveEndpointUrl(target, "", allowLocalCleartext);
            Request req = new Request.Builder()
                    .url(validUrl)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/json")
                    .header("User-Agent", "Sketchware-Pro-AI-Studio")
                    .get()
                    .build();
            try (Response resp = httpClient.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    return null;
                }
                JsonObject obj = parseJsonObject(resp.body().string());
                if (obj == null) return null;
                String username = getJsonString(obj, "username");
                String name = getJsonString(obj, "name");
                String handle = !username.isEmpty() ? "@" + username : "";
                return handle.isEmpty() ? null : new AccountProfile(handle, !name.isEmpty() ? name : handle);
            }
        } catch (IllegalArgumentException | IOException e) {
            return null;
        }
    }

    public void revokeTokenBestEffort(@NonNull String revokeEndpoint, @NonNull String token) {
        try {
            String validUrl = EndpointValidator.resolveEndpointUrl(revokeEndpoint, "", false);
            FormBody body = new FormBody.Builder().add("token", token).build();
            Request req = new Request.Builder().url(validUrl).post(body).build();
            try (Response ignored = httpClient.newCall(req).execute()) {
                // Best effort only
            }
        } catch (RuntimeException | IOException ignored) {
        }
    }

    private TokenResult executeTokenRequest(Request request, List<String> extraSecrets) throws IOException {
        try (Response response = httpClient.newCall(request).execute()) {
            String raw = response.body() != null ? response.body().string() : "";
            JsonObject obj = parseJsonObject(raw);
            if (!response.isSuccessful() || obj == null) {
                String errCode = obj != null ? getJsonString(obj, "error") : "";
                boolean expired = "invalid_grant".equalsIgnoreCase(errCode)
                        || "expired_token".equalsIgnoreCase(errCode);
                boolean cancelled = "access_denied".equalsIgnoreCase(errCode);
                String msg = LogRedactor.redact(extractOAuthError(obj, raw), extraSecrets);
                return new TokenResult(false, cancelled, expired, "", "", "", "", 0L,
                        errCode.isEmpty() ? ("http_" + response.code()) : errCode, msg);
            }
            if (obj.has("error") && !getJsonString(obj, "error").isEmpty()) {
                String err = getJsonString(obj, "error");
                return new TokenResult(false, "access_denied".equalsIgnoreCase(err),
                        "invalid_grant".equalsIgnoreCase(err) || "expired_token".equalsIgnoreCase(err),
                        "", "", "", "", 0L, err, LogRedactor.redact(extractOAuthError(obj, raw), extraSecrets));
            }
            return tokenResultFromJson(obj);
        }
    }

    private static TokenResult tokenResultFromJson(JsonObject obj) {
        String access = getJsonString(obj, "access_token");
        String refresh = getJsonString(obj, "refresh_token");
        String type = getJsonString(obj, "token_type");
        String scope = getJsonString(obj, "scope");
        long expiresIn = 0L;
        if (obj.has("expires_in") && obj.get("expires_in").isJsonPrimitive()) {
            try {
                expiresIn = obj.get("expires_in").getAsLong();
            } catch (RuntimeException ignored) {
            }
        }
        return new TokenResult(!access.isEmpty(), false, false, access, refresh,
                type.isEmpty() ? "Bearer" : type, scope, expiresIn, "", "");
    }

    @Nullable
    private static JsonObject parseJsonObject(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String extractOAuthError(@Nullable JsonObject obj, String raw) {
        if (obj != null) {
            String desc = getJsonString(obj, "error_description");
            String err = getJsonString(obj, "error");
            String msg = getJsonString(obj, "message");
            if (!desc.isEmpty()) return desc;
            if (!msg.isEmpty()) return msg;
            if (!err.isEmpty()) return err;
        }
        return LogRedactor.redact(raw != null && raw.length() > 160 ? raw.substring(0, 160) : (raw == null ? "Unknown error" : raw));
    }

    private static String getJsonString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return "";
        return obj.get(key).getAsString();
    }

    private static int getJsonInt(JsonObject obj, String key, int defVal) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return defVal;
        try {
            return obj.get(key).getAsInt();
        } catch (RuntimeException e) {
            return defVal;
        }
    }
}
