package pro.sketchware.ai.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Non-secret metadata for an OpenAI-compatible or Custom URL AI provider.
 * API keys and custom header values are stored separately in {@link pro.sketchware.ai.security.SecretStore}.
 */
public final class AiProviderConfig {

    public static final String DEFAULT_CHAT_PATH = "chat/completions";
    public static final String DEFAULT_MODELS_PATH = "models";
    public static final double DEFAULT_TEMPERATURE = 0.2;
    public static final int DEFAULT_MAX_TOKENS = 4096;
    public static final int DEFAULT_TIMEOUT_SECONDS = 60;

    private final String id;
    private final String name;
    private final ProviderPreset preset;
    private final ProviderType providerType;
    private final ProviderAuthMethod authMethod;
    private final String baseUrl;
    private final String chatCompletionsPath;
    private final String modelsPath;
    private final AuthType authType;
    private final String authHeaderName;
    private final String modelId;
    private final String oauthClientId;
    private final String oauthScopes;
    private final String oauthAuthorizeUrl;
    private final String oauthTokenUrl;
    private final String oauthRedirectUri;
    private final String googleCloudProject;
    private final String accountLabel;
    private final List<String> customHeaderNames;
    private final double temperature;
    private final int maxTokens;
    private final int timeoutSeconds;
    private final boolean streamingEnabled;
    private final boolean allowLocalCleartext;
    private final ReasoningEffort reasoningEffort;
    private final long updatedAtMs;

    private AiProviderConfig(Builder builder) {
        this.id = builder.id;
        this.name = builder.name;
        this.preset = builder.preset;
        this.providerType = builder.providerType;
        this.authMethod = builder.authMethod;
        this.baseUrl = builder.baseUrl;
        this.chatCompletionsPath = builder.chatCompletionsPath;
        this.modelsPath = builder.modelsPath;
        this.authType = builder.authType;
        this.authHeaderName = builder.authHeaderName;
        this.modelId = builder.modelId;
        this.oauthClientId = builder.oauthClientId;
        this.oauthScopes = builder.oauthScopes;
        this.oauthAuthorizeUrl = builder.oauthAuthorizeUrl;
        this.oauthTokenUrl = builder.oauthTokenUrl;
        this.oauthRedirectUri = builder.oauthRedirectUri;
        this.googleCloudProject = builder.googleCloudProject;
        this.accountLabel = builder.accountLabel;
        this.customHeaderNames = Collections.unmodifiableList(new ArrayList<>(builder.customHeaderNames));
        this.temperature = builder.temperature;
        this.maxTokens = builder.maxTokens;
        this.timeoutSeconds = builder.timeoutSeconds;
        this.streamingEnabled = builder.streamingEnabled;
        this.allowLocalCleartext = builder.allowLocalCleartext;
        this.reasoningEffort = builder.reasoningEffort;
        this.updatedAtMs = builder.updatedAtMs;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public ProviderPreset getPreset() {
        return preset;
    }

    public ProviderType getProviderType() {
        return providerType != null ? providerType : ProviderType.infer(baseUrl, preset);
    }

    public ProviderAuthMethod getAuthMethod() {
        return authMethod != null ? authMethod : ProviderAuthMethod.fromAuthType(authType);
    }

    public String getOauthClientId() {
        return oauthClientId != null ? oauthClientId : "";
    }

    public String getOauthScopes() {
        return oauthScopes != null ? oauthScopes : "";
    }

    public String getOauthAuthorizeUrl() {
        return oauthAuthorizeUrl != null ? oauthAuthorizeUrl : "";
    }

    public String getOauthTokenUrl() {
        return oauthTokenUrl != null ? oauthTokenUrl : "";
    }

    public String getOauthRedirectUri() {
        return oauthRedirectUri != null ? oauthRedirectUri : "";
    }

    public String getGoogleCloudProject() {
        return googleCloudProject != null ? googleCloudProject : "";
    }

    public String getAccountLabel() {
        return accountLabel != null ? accountLabel : "";
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getChatCompletionsPath() {
        return chatCompletionsPath;
    }

    public String getModelsPath() {
        return modelsPath;
    }

    public AuthType getAuthType() {
        return authType;
    }

    public String getAuthHeaderName() {
        return authHeaderName;
    }

    public String getModelId() {
        return modelId;
    }

    public List<String> getCustomHeaderNames() {
        return customHeaderNames;
    }

    public double getTemperature() {
        return temperature;
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public boolean isStreamingEnabled() {
        return streamingEnabled;
    }

    public boolean isAllowLocalCleartext() {
        return allowLocalCleartext;
    }

    public ReasoningEffort getReasoningEffort() {
        return reasoningEffort != null ? reasoningEffort : ReasoningEffort.DEFAULT;
    }

    public long getUpdatedAtMs() {
        return updatedAtMs;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String id = UUID.randomUUID().toString();
        private String name = "";
        private ProviderPreset preset = ProviderPreset.OPENAI_COMPATIBLE;
        private ProviderType providerType = null;
        private ProviderAuthMethod authMethod = null;
        private String baseUrl = "https://api.openai.com/v1";
        private String chatCompletionsPath = DEFAULT_CHAT_PATH;
        private String modelsPath = DEFAULT_MODELS_PATH;
        private AuthType authType = AuthType.BEARER_TOKEN;
        private String authHeaderName = AuthType.BEARER_TOKEN.getDefaultHeaderName();
        private String modelId = "";
        private String oauthClientId = "";
        private String oauthScopes = "";
        private String oauthAuthorizeUrl = "";
        private String oauthTokenUrl = "";
        private String oauthRedirectUri = "";
        private String googleCloudProject = "";
        private String accountLabel = "";
        private List<String> customHeaderNames = new ArrayList<>();
        private double temperature = DEFAULT_TEMPERATURE;
        private int maxTokens = DEFAULT_MAX_TOKENS;
        private int timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
        private boolean streamingEnabled = true;
        private boolean allowLocalCleartext = false;
        private ReasoningEffort reasoningEffort = ReasoningEffort.DEFAULT;
        private long updatedAtMs = System.currentTimeMillis();

        public Builder() {
        }

        private Builder(AiProviderConfig source) {
            this.id = source.id;
            this.name = source.name;
            this.preset = source.preset;
            this.providerType = source.providerType;
            this.authMethod = source.authMethod;
            this.baseUrl = source.baseUrl;
            this.chatCompletionsPath = source.chatCompletionsPath;
            this.modelsPath = source.modelsPath;
            this.authType = source.authType;
            this.authHeaderName = source.authHeaderName;
            this.modelId = source.modelId;
            this.oauthClientId = source.oauthClientId;
            this.oauthScopes = source.oauthScopes;
            this.oauthAuthorizeUrl = source.oauthAuthorizeUrl;
            this.oauthTokenUrl = source.oauthTokenUrl;
            this.oauthRedirectUri = source.oauthRedirectUri;
            this.googleCloudProject = source.googleCloudProject;
            this.accountLabel = source.accountLabel;
            this.customHeaderNames = new ArrayList<>(source.customHeaderNames);
            this.temperature = source.temperature;
            this.maxTokens = source.maxTokens;
            this.timeoutSeconds = source.timeoutSeconds;
            this.streamingEnabled = source.streamingEnabled;
            this.allowLocalCleartext = source.allowLocalCleartext;
            this.reasoningEffort = source.getReasoningEffort();
            this.updatedAtMs = source.updatedAtMs;
        }

        public Builder id(String id) {
            this.id = id;
            return this;
        }

        public Builder name(String name) {
            this.name = name != null ? name.trim() : "";
            return this;
        }

        public Builder preset(ProviderPreset preset) {
            this.preset = preset != null ? preset : ProviderPreset.OPENAI_COMPATIBLE;
            return this;
        }

        public Builder providerType(ProviderType providerType) {
            this.providerType = providerType;
            return this;
        }

        public Builder authMethod(ProviderAuthMethod authMethod) {
            this.authMethod = authMethod;
            return this;
        }

        public Builder oauthClientId(String oauthClientId) {
            this.oauthClientId = oauthClientId != null ? oauthClientId.trim() : "";
            return this;
        }

        public Builder oauthScopes(String oauthScopes) {
            this.oauthScopes = oauthScopes != null ? oauthScopes.trim() : "";
            return this;
        }

        public Builder oauthAuthorizeUrl(String oauthAuthorizeUrl) {
            this.oauthAuthorizeUrl = oauthAuthorizeUrl != null ? oauthAuthorizeUrl.trim() : "";
            return this;
        }

        public Builder oauthTokenUrl(String oauthTokenUrl) {
            this.oauthTokenUrl = oauthTokenUrl != null ? oauthTokenUrl.trim() : "";
            return this;
        }

        public Builder oauthRedirectUri(String oauthRedirectUri) {
            this.oauthRedirectUri = oauthRedirectUri != null ? oauthRedirectUri.trim() : "";
            return this;
        }

        public Builder googleCloudProject(String googleCloudProject) {
            this.googleCloudProject = googleCloudProject != null ? googleCloudProject.trim() : "";
            return this;
        }

        public Builder accountLabel(String accountLabel) {
            this.accountLabel = accountLabel != null ? accountLabel.trim() : "";
            return this;
        }

        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl != null ? baseUrl.trim() : "";
            return this;
        }

        public Builder chatCompletionsPath(String chatCompletionsPath) {
            this.chatCompletionsPath = chatCompletionsPath != null ? chatCompletionsPath.trim() : DEFAULT_CHAT_PATH;
            return this;
        }

        public Builder modelsPath(String modelsPath) {
            this.modelsPath = modelsPath != null ? modelsPath.trim() : "";
            return this;
        }

        public Builder authType(AuthType authType) {
            this.authType = authType != null ? authType : AuthType.BEARER_TOKEN;
            return this;
        }

        public Builder authHeaderName(String authHeaderName) {
            this.authHeaderName = authHeaderName != null ? authHeaderName.trim() : "";
            return this;
        }

        public Builder modelId(String modelId) {
            this.modelId = modelId != null ? modelId.trim() : "";
            return this;
        }

        public Builder customHeaderNames(List<String> customHeaderNames) {
            this.customHeaderNames = customHeaderNames != null ? new ArrayList<>(customHeaderNames) : new ArrayList<>();
            return this;
        }

        public Builder temperature(double temperature) {
            this.temperature = temperature;
            return this;
        }

        public Builder maxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
            return this;
        }

        public Builder timeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
            return this;
        }

        public Builder streamingEnabled(boolean streamingEnabled) {
            this.streamingEnabled = streamingEnabled;
            return this;
        }

        public Builder allowLocalCleartext(boolean allowLocalCleartext) {
            this.allowLocalCleartext = allowLocalCleartext;
            return this;
        }

        public Builder updatedAtMs(long updatedAtMs) {
            this.updatedAtMs = updatedAtMs;
            return this;
        }

        public Builder reasoningEffort(ReasoningEffort reasoningEffort) {
            this.reasoningEffort = reasoningEffort != null ? reasoningEffort : ReasoningEffort.DEFAULT;
            return this;
        }

        public AiProviderConfig build() {
            if (id == null || id.trim().isEmpty()) {
                id = UUID.randomUUID().toString();
            }
            if (authHeaderName.isEmpty() && authType != AuthType.NONE) {
                authHeaderName = authType.getDefaultHeaderName();
            }
            return new AiProviderConfig(this);
        }
    }
}
