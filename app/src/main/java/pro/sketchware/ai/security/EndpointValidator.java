package pro.sketchware.ai.security;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Validates AI/MCP HTTP endpoints and custom headers.
 * Enforces HTTPS by default and prohibits credentials in URLs or header injection characters.
 */
public final class EndpointValidator {

    private static final Pattern HEADER_NAME_PATTERN = Pattern.compile("^[!#$%&'*+\\-.^_`|~0-9A-Za-z]+$");

    private EndpointValidator() {
    }

    public static String validateBaseUrl(String rawUrl, boolean allowLocalCleartext) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            throw new IllegalArgumentException("Base URL must not be empty");
        }
        String trimmed = rawUrl.trim();
        if (containsControlChars(trimmed)) {
            throw new IllegalArgumentException("URL contains invalid control characters");
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid URL syntax: " + e.getReason(), e);
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        String host = uri.getHost();
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("URL must include a valid host");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("URL must not embed username or password credentials");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Base URL must not contain query parameters or fragments");
        }
        if ("https".equals(scheme)) {
            return stripTrailingSlash(trimmed);
        }
        if ("http".equals(scheme)) {
            if (allowLocalCleartext && isLoopbackHost(host)) {
                return stripTrailingSlash(trimmed);
            }
            throw new IllegalArgumentException("HTTPS is required for remote endpoints (http:// is allowed only for localhost with cleartext enabled)");
        }
        throw new IllegalArgumentException("Unsupported URL scheme: " + scheme + " (expected https)");
    }

    public static String resolveEndpointUrl(String baseUrl, String pathOrUrl, boolean allowLocalCleartext) {
        String normalizedBase = validateBaseUrl(baseUrl, allowLocalCleartext);
        if (pathOrUrl == null || pathOrUrl.trim().isEmpty()) {
            return normalizedBase;
        }
        String candidate = pathOrUrl.trim();
        if (containsControlChars(candidate)) {
            throw new IllegalArgumentException("Endpoint path contains invalid control characters");
        }
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return validateEndpointFullUrl(candidate, allowLocalCleartext);
        }
        while (candidate.startsWith("/")) {
            candidate = candidate.substring(1);
        }
        if (normalizedBase.endsWith("/v1") && candidate.startsWith("v1/")) {
            candidate = candidate.substring(3);
        }
        String resolved = candidate.isEmpty() ? normalizedBase : normalizedBase + "/" + candidate;
        return validateEndpointFullUrl(resolved, allowLocalCleartext);
    }

    private static String validateEndpointFullUrl(String url, boolean allowLocalCleartext) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid endpoint URL: " + e.getReason(), e);
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        String host = uri.getHost();
        if (host == null || host.trim().isEmpty() || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("Endpoint URL must include a valid host without embedded credentials");
        }
        if ("https".equals(scheme)) {
            return url;
        }
        if ("http".equals(scheme) && allowLocalCleartext && isLoopbackHost(host)) {
            return url;
        }
        throw new IllegalArgumentException("HTTPS is required for endpoint: " + LogRedactor.redactUrlQuery(url));
    }

    public static void validateHeaderName(String name) {
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("Header name must not be empty");
        }
        String trimmed = name.trim();
        if (!HEADER_NAME_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Invalid HTTP header name: " + trimmed);
        }
    }

    public static void validateHeaderValue(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Header value must not be null");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || (c < 0x20 && c != '\t') || c == 0x7f) {
                throw new IllegalArgumentException("Header value contains illegal control characters");
            }
        }
    }

    public static void validateHeaders(Map<String, String> headers) {
        if (headers == null) {
            return;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            validateHeaderName(entry.getKey());
            validateHeaderValue(entry.getValue());
        }
    }

    public static boolean isLoopbackHost(String host) {
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        return "localhost".equals(lower)
                || "127.0.0.1".equals(lower)
                || "::1".equals(lower)
                || "[::1]".equals(lower);
    }

    private static boolean containsControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c <= 0x1F || c == 0x7F) {
                return true;
            }
        }
        return false;
    }

    public static Map<String, String> parseCustomHeaders(String raw) {
        Map<String, String> map = new LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) {
            return map;
        }
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            int sep = trimmed.indexOf(':');
            if (sep <= 0) {
                throw new IllegalArgumentException("Expected 'Header-Name: value' format");
            }
            String name = trimmed.substring(0, sep).trim();
            String value = trimmed.substring(sep + 1).trim();
            validateHeaderName(name);
            validateHeaderValue(value);
            map.put(name, value);
        }
        return map;
    }

    public static String formatCustomHeaders(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(entry.getKey()).append(": ").append(entry.getValue());
        }
        return sb.toString();
    }

    private static String stripTrailingSlash(String url) {
        String result = url;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
