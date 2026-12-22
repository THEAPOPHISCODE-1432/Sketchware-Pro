package pro.sketchware.ai.model;

/**
 * HTTP authentication strategies supported for AI provider endpoints.
 */
public enum AuthType {
    BEARER_TOKEN("Authorization", "Bearer "),
    API_KEY_HEADER("x-api-key", ""),
    CUSTOM_HEADER("X-Custom-Auth", ""),
    NONE("", "");

    private final String defaultHeaderName;
    private final String valuePrefix;

    AuthType(String defaultHeaderName, String valuePrefix) {
        this.defaultHeaderName = defaultHeaderName;
        this.valuePrefix = valuePrefix;
    }

    public String getDefaultHeaderName() {
        return defaultHeaderName;
    }

    public String getValuePrefix() {
        return valuePrefix;
    }

    public boolean requiresSecret() {
        return this != NONE;
    }
}
