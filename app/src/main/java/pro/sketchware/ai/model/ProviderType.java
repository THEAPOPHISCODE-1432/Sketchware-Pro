package pro.sketchware.ai.model;

/**
 * First-class AI provider families supported cleanly via official protocols and auth flows.
 */
public enum ProviderType {
    GOOGLE_ANTIGRAVITY(
            "Google Antigravity",
            "Antigravity",
            "https://generativelanguage.googleapis.com",
            "v1beta/interactions",
            "v1beta/models",
            AuthType.API_KEY_HEADER,
            "x-goog-api-key",
            ProviderAuthMethod.API_KEY,
            "antigravity-preview-09-2026",
            true,
            false,
            "Connects via official Gemini Interactions API (/v1beta/interactions) using Gemini API Key or Google OAuth 2.0 PKCE. Private Antigravity desktop OAuth endpoints are not reverse-engineered."
    ),
    ANTHROPIC_CLAUDE(
            "Anthropic Claude",
            "Claude",
            "https://api.anthropic.com",
            "v1/messages",
            "v1/models",
            AuthType.API_KEY_HEADER,
            "x-api-key",
            ProviderAuthMethod.API_KEY,
            "claude-sonnet-4-20250514",
            false,
            false,
            "Uses official Anthropic Console API keys (/v1/messages). A claude.ai web/Pro/Max subscription does not grant API billing credits."
    ),
    OPENAI(
            "OpenAI API",
            "OpenAI",
            "https://api.openai.com/v1",
            "chat/completions",
            "models",
            AuthType.BEARER_TOKEN,
            "Authorization",
            ProviderAuthMethod.API_KEY,
            "gpt-4o-mini",
            false,
            false,
            "Uses official OpenAI API keys (api.openai.com). OpenAI API billing is completely separate from ChatGPT Plus or Pro consumer subscriptions."
    ),
    GOOGLE_GEMINI(
            "Google Gemini",
            "Gemini",
            "https://generativelanguage.googleapis.com",
            "v1beta/models/{model}:generateContent",
            "v1beta/models",
            AuthType.API_KEY_HEADER,
            "x-goog-api-key",
            ProviderAuthMethod.OAUTH2_PKCE,
            "gemini-2.5-flash",
            true,
            false,
            "Supports official Google OAuth 2.0 Authorization Code + PKCE (Custom Tabs + custom Android/Web Client ID) or Gemini API Key."
    ),
    GITHUB_COPILOT(
            "GitHub / Copilot",
            "GitHub",
            "https://api.github.com",
            "",
            "",
            AuthType.BEARER_TOKEN,
            "Authorization",
            ProviderAuthMethod.GITHUB_DEVICE_FLOW,
            "gpt-4o",
            false,
            true,
            "Connects your verified GitHub account via official OAuth 2.0 Device Flow. Third-party apps cannot reuse VS Code's internal Copilot session endpoint; supply an official Azure AI Foundry / compatible URL for inference."
    ),
    GITLAB(
            "GitLab Account",
            "GitLab",
            "https://gitlab.com",
            "",
            "",
            AuthType.BEARER_TOKEN,
            "Authorization",
            ProviderAuthMethod.OAUTH2_PKCE,
            "",
            true,
            false,
            "Connects your GitLab.com or self-hosted HTTPS GitLab instance via official OAuth 2.0 PKCE or Personal Access Token (api/read_user) using GitLab REST v4."
    ),
    ANTIGEM_BRIDGE(
            "AntiGem Bridge",
            "Bridge",
            "http://127.0.0.1:1234",
            "api/health",
            "",
            AuthType.BEARER_TOKEN,
            "Authorization",
            ProviderAuthMethod.BEARER_TOKEN,
            "antigem-bridge",
            false,
            false,
            "Optional HTTP connector for pairing Sketchware Pro with your running AntiGem agy_ide_bridge server on localhost:1234 or trusted remote HTTPS."
    ),
    CUSTOM_COMPATIBLE(
            "Custom / Compatible API",
            "Custom",
            "https://api.openai.com/v1",
            "chat/completions",
            "models",
            AuthType.BEARER_TOKEN,
            "Authorization",
            ProviderAuthMethod.API_KEY,
            "gpt-4o-mini",
            false,
            false,
            "Connect any HTTPS OpenAI-compatible or custom server (OpenRouter, Groq, Azure AI Foundry, DeepSeek, or localhost server)."
    );

    private final String displayName;
    private final String shortTag;
    private final String defaultBaseUrl;
    private final String defaultChatPath;
    private final String defaultModelsPath;
    private final AuthType defaultAuthType;
    private final String defaultAuthHeaderName;
    private final ProviderAuthMethod defaultAuthMethod;
    private final String defaultModelId;
    private final boolean oauthPkceSupported;
    private final boolean deviceFlowSupported;
    private final String officialComplianceNote;

    ProviderType(String displayName,
                 String shortTag,
                 String defaultBaseUrl,
                 String defaultChatPath,
                 String defaultModelsPath,
                 AuthType defaultAuthType,
                 String defaultAuthHeaderName,
                 ProviderAuthMethod defaultAuthMethod,
                 String defaultModelId,
                 boolean oauthPkceSupported,
                 boolean deviceFlowSupported,
                 String officialComplianceNote) {
        this.displayName = displayName;
        this.shortTag = shortTag;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultChatPath = defaultChatPath;
        this.defaultModelsPath = defaultModelsPath;
        this.defaultAuthType = defaultAuthType;
        this.defaultAuthHeaderName = defaultAuthHeaderName;
        this.defaultAuthMethod = defaultAuthMethod;
        this.defaultModelId = defaultModelId;
        this.oauthPkceSupported = oauthPkceSupported;
        this.deviceFlowSupported = deviceFlowSupported;
        this.officialComplianceNote = officialComplianceNote;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getShortTag() {
        return shortTag;
    }

    public String getDefaultBaseUrl() {
        return defaultBaseUrl;
    }

    public String getDefaultChatPath() {
        return defaultChatPath;
    }

    public String getDefaultModelsPath() {
        return defaultModelsPath;
    }

    public AuthType getDefaultAuthType() {
        return defaultAuthType;
    }

    public String getDefaultAuthHeaderName() {
        return defaultAuthHeaderName;
    }

    public ProviderAuthMethod getDefaultAuthMethod() {
        return defaultAuthMethod;
    }

    public String getDefaultModelId() {
        return defaultModelId;
    }

    public boolean isOAuthPkceSupported() {
        return oauthPkceSupported;
    }

    public boolean isDeviceFlowSupported() {
        return deviceFlowSupported;
    }

    public String getOfficialComplianceNote() {
        return officialComplianceNote;
    }

    public static ProviderType infer(String baseUrl, ProviderPreset preset) {
        if (baseUrl != null) {
            String lower = baseUrl.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("api.anthropic.com")) {
                return ANTHROPIC_CLAUDE;
            }
            if (lower.contains("api.openai.com")) {
                return OPENAI;
            }
            if (lower.contains("generativelanguage.googleapis.com")) {
                return GOOGLE_GEMINI;
            }
            if (lower.contains("api.github.com") || lower.contains("githubcopilot.com")) {
                return GITHUB_COPILOT;
            }
            if (lower.contains("gitlab")) {
                return GITLAB;
            }
            if (lower.contains(":1234/api")) {
                return ANTIGEM_BRIDGE;
            }
        }
        return CUSTOM_COMPATIBLE;
    }
}
