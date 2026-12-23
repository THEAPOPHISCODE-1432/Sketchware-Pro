package pro.sketchware.ai.model;

/**
 * Authentication mechanisms used to connect official AI provider accounts cleanly.
 */
public enum ProviderAuthMethod {
    API_KEY("API Key"),
    OAUTH2_PKCE("OAuth 2.0 (PKCE)"),
    GITHUB_DEVICE_FLOW("GitHub Device Flow"),
    BEARER_TOKEN("Bearer Token"),
    CUSTOM_HEADER("Custom Auth Header"),
    NONE("No Auth (Local)");

    private final String displayName;

    ProviderAuthMethod(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isOAuthBased() {
        return this == OAUTH2_PKCE || this == GITHUB_DEVICE_FLOW;
    }

    public boolean requiresCredential() {
        return this != NONE;
    }

    public static ProviderAuthMethod fromAuthType(AuthType authType) {
        if (authType == null) return API_KEY;
        return switch (authType) {
            case BEARER_TOKEN -> BEARER_TOKEN;
            case API_KEY_HEADER -> API_KEY;
            case CUSTOM_HEADER -> CUSTOM_HEADER;
            case NONE -> NONE;
        };
    }
}
