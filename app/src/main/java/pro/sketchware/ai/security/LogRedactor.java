package pro.sketchware.ai.security;

import java.util.Collection;
import java.util.Collections;
import java.util.regex.Pattern;

/**
 * Masks and redacts API keys, bearer tokens, and secret header values before UI display or logging.
 */
public final class LogRedactor {

    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._\\-+/=]+");
    private static final Pattern TOKEN_KEY_PATTERN = Pattern.compile(
            "\\b(sk-ant-[A-Za-z0-9_\\-]{8,}|sk-[A-Za-z0-9_\\-]{8,}|AIza[0-9A-Za-z_\\-]{16,}|"
                    + "gh[pousr]_[A-Za-z0-9_]{8,}|github_pat_[A-Za-z0-9_]{12,}|ya29\\.[A-Za-z0-9_\\-.]{8,}|1//[A-Za-z0-9_\\-.]{8,})\\b");
    private static final Pattern QUERY_SECRET_PATTERN = Pattern.compile(
            "(?i)([?&](?:api_key|key|token|secret|access_token|refresh_token|code|code_verifier)=)[^&#\\s]+");
    private static final Pattern JSON_SECRET_PATTERN = Pattern.compile(
            "(?i)(\"(?:access_token|refresh_token|id_token|client_secret|api_key|x-api-key)\"\\s*:\\s*\")[^\"]+(\")");

    private LogRedactor() {
    }

    public static String maskSecret(String secret) {
        if (secret == null || secret.isEmpty()) {
            return "";
        }
        if (secret.length() <= 6) {
            return "••••••";
        }
        return "••••" + secret.substring(secret.length() - 4);
    }

    public static String redact(String text) {
        return redact(text, Collections.emptyList());
    }

    public static String redact(String text, Collection<String> knownSecrets) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String sanitized = text;
        if (knownSecrets != null) {
            for (String secret : knownSecrets) {
                if (secret != null && secret.length() >= 4) {
                    sanitized = sanitized.replace(secret, "[REDACTED]");
                }
            }
        }
        sanitized = BEARER_PATTERN.matcher(sanitized).replaceAll("$1[REDACTED]");
        sanitized = TOKEN_KEY_PATTERN.matcher(sanitized).replaceAll("[REDACTED]");
        sanitized = JSON_SECRET_PATTERN.matcher(sanitized).replaceAll("$1[REDACTED]$2");
        return QUERY_SECRET_PATTERN.matcher(sanitized).replaceAll("$1[REDACTED]");
    }

    public static String redactUrlQuery(String url) {
        if (url == null) return "";
        return QUERY_SECRET_PATTERN.matcher(url).replaceAll("$1[REDACTED]");
    }
}
