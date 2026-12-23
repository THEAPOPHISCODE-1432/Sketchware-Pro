package pro.sketchware.ai.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import pro.sketchware.ai.security.EndpointValidator;

/**
 * RFC 7636 PKCE generator, OAuth 2.0 state validator, and redirect URI sanitizer.
 */
public final class OAuthPkceUtil {

    public static final String DEFAULT_REDIRECT_URI = "pro.sketchware://oauth/callback";
    public static final String CUSTOM_SCHEME = "pro.sketchware";
    public static final String CUSTOM_HOST = "oauth";
    public static final String CUSTOM_PATH = "/callback";

    private static final SecureRandom RANDOM = new SecureRandom();

    public static final class CallbackParseResult {
        public enum Status {
            SUCCESS,
            CANCELLED,
            ERROR,
            STATE_MISMATCH,
            INVALID_REDIRECT
        }

        private final Status status;
        private final String code;
        private final String error;
        private final String errorDescription;

        private CallbackParseResult(Status status, String code, String error, String errorDescription) {
            this.status = status;
            this.code = code != null ? code : "";
            this.error = error != null ? error : "";
            this.errorDescription = errorDescription != null ? errorDescription : "";
        }

        public Status getStatus() {
            return status;
        }

        public String getCode() {
            return code;
        }

        public String getError() {
            return error;
        }

        public String getErrorDescription() {
            return errorDescription;
        }

        public boolean isSuccess() {
            return status == Status.SUCCESS;
        }
    }

    private OAuthPkceUtil() {
    }

    public static String generateCodeVerifier() {
        byte[] bytes = new byte[64];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String computeS256Challenge(@NonNull String codeVerifier) {
        if (codeVerifier.length() < 43 || codeVerifier.length() > 128) {
            throw new IllegalArgumentException("PKCE code_verifier length must be between 43 and 128 chars");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hashed);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static String generateState() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static boolean isValidRedirectUri(@Nullable String redirectUri) {
        if (redirectUri == null || redirectUri.trim().isEmpty()) {
            return false;
        }
        try {
            URI uri = new URI(redirectUri.trim());
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
            String path = uri.getPath() != null ? uri.getPath() : "";
            if (CUSTOM_SCHEME.equals(scheme)) {
                return CUSTOM_HOST.equals(host) && CUSTOM_PATH.equals(path);
            }
            if ("https".equals(scheme) && !host.isEmpty() && uri.getRawUserInfo() == null) {
                return true;
            }
            return isLoopbackCallbackUri(uri);
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Checks whether a pasted/intercepted URL is a local loopback OAuth callback
     * (http://127.0.0.1:<port>/... or http://localhost:<port>/...), matching OpenCode/CLI flows.
     */
    public static boolean isLoopbackCallbackUri(@NonNull URI uri) {
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        return "http".equals(scheme)
                && ("127.0.0.1".equals(host) || "localhost".equals(host) || "[::1]".equals(host))
                && uri.getRawUserInfo() == null;
    }

    public static boolean isLoopbackCallbackString(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return false;
        try {
            URI uri = new URI(rawUrl.trim());
            if (!isLoopbackCallbackUri(uri)) return false;
            Map<String, String> q = parseQueryParams(uri.getRawQuery());
            return q.containsKey("code") || q.containsKey("state") || q.containsKey("error");
        } catch (URISyntaxException e) {
            return false;
        }
    }

    public static String buildAuthorizationUrl(@NonNull String authorizeEndpoint,
                                             @NonNull String clientId,
                                             @NonNull String redirectUri,
                                             @NonNull String scope,
                                             @NonNull String state,
                                             @NonNull String codeChallenge,
                                             @Nullable Map<String, String> extraParams,
                                             boolean allowLocalCleartext) {
        String validEndpoint = EndpointValidator.resolveEndpointUrl(authorizeEndpoint, "", allowLocalCleartext);
        if (clientId.trim().isEmpty()) {
            throw new IllegalArgumentException("OAuth Client ID is required");
        }
        if (!isValidRedirectUri(redirectUri)) {
            throw new IllegalArgumentException("Invalid OAuth redirect URI");
        }
        if (state.trim().isEmpty() || codeChallenge.trim().isEmpty()) {
            throw new IllegalArgumentException("OAuth state and PKCE code_challenge are required");
        }

        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId.trim());
        params.put("redirect_uri", redirectUri.trim());
        if (!scope.trim().isEmpty()) {
            params.put("scope", scope.trim());
        }
        params.put("state", state.trim());
        params.put("code_challenge", codeChallenge.trim());
        params.put("code_challenge_method", "S256");
        if (extraParams != null) {
            for (Map.Entry<String, String> entry : extraParams.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    params.put(entry.getKey(), entry.getValue());
                }
            }
        }

        StringBuilder sb = new StringBuilder(validEndpoint);
        sb.append(validEndpoint.contains("?") ? '&' : '?');
        boolean first = true;
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!first) sb.append('&');
            first = false;
            sb.append(urlEncode(entry.getKey())).append('=').append(urlEncode(entry.getValue()));
        }
        return sb.toString();
    }

    public static CallbackParseResult parseCallback(@Nullable String callbackUrl,
                                                    @NonNull String expectedState,
                                                    @NonNull String expectedRedirectUri) {
        if (callbackUrl == null || callbackUrl.trim().isEmpty()) {
            return new CallbackParseResult(CallbackParseResult.Status.INVALID_REDIRECT, "",
                    "invalid_redirect", "Empty callback URI");
        }
        URI incoming;
        URI expected;
        try {
            incoming = new URI(callbackUrl.trim());
            expected = new URI(expectedRedirectUri.trim());
        } catch (URISyntaxException e) {
            return new CallbackParseResult(CallbackParseResult.Status.INVALID_REDIRECT, "",
                    "invalid_redirect", "Malformed OAuth callback URI");
        }

        boolean matchesExpected = equalsIgnoreCase(incoming.getScheme(), expected.getScheme())
                && equalsIgnoreCase(incoming.getHost(), expected.getHost())
                && equalsExact(incoming.getPath(), expected.getPath());
        boolean validLoopback = isLoopbackCallbackUri(incoming) && isLoopbackCallbackUri(expected);
        if (!matchesExpected && !validLoopback) {
            return new CallbackParseResult(CallbackParseResult.Status.INVALID_REDIRECT, "",
                    "invalid_redirect", "Redirect URI does not match configured callback route");
        }

        Map<String, String> query = parseQueryParams(incoming.getRawQuery());
        String state = query.get("state");
        if (state == null || !constantTimeEquals(state, expectedState)) {
            return new CallbackParseResult(CallbackParseResult.Status.STATE_MISMATCH, "",
                    "state_mismatch", "OAuth state verification failed (possible CSRF mismatch)");
        }

        String error = query.get("error");
        String desc = query.get("error_description");
        if (error != null && !error.isEmpty()) {
            if ("access_denied".equalsIgnoreCase(error) || "cancelled".equalsIgnoreCase(error)) {
                return new CallbackParseResult(CallbackParseResult.Status.CANCELLED, "",
                        error, desc != null && !desc.isEmpty() ? desc : "Authorization was cancelled by the user");
            }
            return new CallbackParseResult(CallbackParseResult.Status.ERROR, "",
                    error, desc != null && !desc.isEmpty() ? desc : error);
        }

        String code = query.get("code");
        if (code == null || code.trim().isEmpty()) {
            return new CallbackParseResult(CallbackParseResult.Status.ERROR, "",
                    "missing_code", "Authorization callback did not return an authorization code");
        }

        return new CallbackParseResult(CallbackParseResult.Status.SUCCESS, code.trim(), "", "");
    }

    public static Map<String, String> parseQueryParams(@Nullable String rawQuery) {
        Map<String, String> out = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return out;
        }
        String[] pairs = rawQuery.split("&");
        for (String pair : pairs) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? urlDecode(pair.substring(0, eq)) : urlDecode(pair);
            String v = eq >= 0 ? urlDecode(pair.substring(eq + 1)) : "";
            out.put(k, v);
        }
        return out;
    }

    private static boolean constantTimeEquals(@NonNull String a, @NonNull String b) {
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static boolean equalsIgnoreCase(@Nullable String a, @Nullable String b) {
        return a != null && b != null && a.equalsIgnoreCase(b);
    }

    private static boolean equalsExact(@Nullable String a, @Nullable String b) {
        String normA = a != null ? a : "";
        String normB = b != null ? b : "";
        return normA.equals(normB);
    }

    private static String urlEncode(String val) {
        return URLEncoder.encode(val, StandardCharsets.UTF_8);
    }

    private static String urlDecode(String val) {
        return URLDecoder.decode(val, StandardCharsets.UTF_8);
    }
}
