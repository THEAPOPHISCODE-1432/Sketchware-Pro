package pro.sketchware.ai.model;

/**
 * Global non-secret settings for AI Studio behavior and safety controls.
 */
public final class AiStudioSettings {

    public static final String DEFAULT_SYSTEM_PROMPT =
            "You are an expert Android engineer integrated into Sketchware Pro. "
                    + "Inspect existing project files before proposing edits, preserve Sketchware metadata, "
                    + "never fabricate compilation results, and produce complete, idiomatic Material 3 Android code.";

    private final String activeProviderId;
    private final String systemPrompt;
    private final String customInstructions;
    private final double defaultTemperature;
    private final int defaultMaxTokens;
    private final int defaultTimeoutSeconds;
    private final boolean streamingByDefault;
    private final boolean autoBackupBeforeEdit;
    private final boolean requireApprovalBeforeEdit;
    private final String providerSelectionMode;
    private final boolean allowProviderFallback;
    private final boolean requireFallbackConfirmation;
    private final java.util.List<String> fallbackProviderIds;
    private final boolean promptVariablesEnabled;
    private final java.util.Map<String, String> promptVariables;

    private AiStudioSettings(Builder builder) {
        this.activeProviderId = builder.activeProviderId;
        this.systemPrompt = builder.systemPrompt;
        this.customInstructions = builder.customInstructions;
        this.defaultTemperature = builder.defaultTemperature;
        this.defaultMaxTokens = builder.defaultMaxTokens;
        this.defaultTimeoutSeconds = builder.defaultTimeoutSeconds;
        this.streamingByDefault = builder.streamingByDefault;
        this.autoBackupBeforeEdit = builder.autoBackupBeforeEdit;
        this.requireApprovalBeforeEdit = builder.requireApprovalBeforeEdit;
        this.providerSelectionMode = builder.providerSelectionMode;
        this.allowProviderFallback = builder.allowProviderFallback;
        this.requireFallbackConfirmation = builder.requireFallbackConfirmation;
        this.fallbackProviderIds = java.util.Collections.unmodifiableList(
                new java.util.ArrayList<>(builder.fallbackProviderIds));
        this.promptVariablesEnabled = builder.promptVariablesEnabled;
        this.promptVariables = java.util.Collections.unmodifiableMap(
                new java.util.LinkedHashMap<>(builder.promptVariables));
    }

    public static AiStudioSettings defaults() {
        return new Builder().build();
    }

    public String getActiveProviderId() {
        return activeProviderId;
    }

    public String getSystemPrompt() {
        return systemPrompt;
    }

    public String getCustomInstructions() {
        return customInstructions;
    }

    public double getDefaultTemperature() {
        return defaultTemperature;
    }

    public int getDefaultMaxTokens() {
        return defaultMaxTokens;
    }

    public int getDefaultTimeoutSeconds() {
        return defaultTimeoutSeconds;
    }

    public boolean isStreamingByDefault() {
        return streamingByDefault;
    }

    public boolean isAutoBackupBeforeEdit() {
        return autoBackupBeforeEdit;
    }

    public boolean isRequireApprovalBeforeEdit() {
        return requireApprovalBeforeEdit;
    }

    public String getProviderSelectionMode() {
        return providerSelectionMode != null && !providerSelectionMode.isEmpty()
                ? providerSelectionMode : "MANUAL";
    }

    public boolean isAllowProviderFallback() {
        return allowProviderFallback;
    }

    public boolean isRequireFallbackConfirmation() {
        return requireFallbackConfirmation;
    }

    public java.util.List<String> getFallbackProviderIds() {
        return fallbackProviderIds != null
                ? fallbackProviderIds
                : java.util.Collections.emptyList();
    }

    public boolean isPromptVariablesEnabled() {
        return promptVariablesEnabled;
    }

    public java.util.Map<String, String> getPromptVariables() {
        return promptVariables != null
                ? promptVariables
                : java.util.Collections.emptyMap();
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String activeProviderId = "";
        private String systemPrompt = DEFAULT_SYSTEM_PROMPT;
        private String customInstructions = "";
        private double defaultTemperature = AiProviderConfig.DEFAULT_TEMPERATURE;
        private int defaultMaxTokens = AiProviderConfig.DEFAULT_MAX_TOKENS;
        private int defaultTimeoutSeconds = AiProviderConfig.DEFAULT_TIMEOUT_SECONDS;
        private boolean streamingByDefault = true;
        private boolean autoBackupBeforeEdit = true;
        private boolean requireApprovalBeforeEdit = true;
        private String providerSelectionMode = "MANUAL";
        private boolean allowProviderFallback = false;
        private boolean requireFallbackConfirmation = true;
        private java.util.List<String> fallbackProviderIds = new java.util.ArrayList<>();
        private boolean promptVariablesEnabled = true;
        private java.util.Map<String, String> promptVariables = new java.util.LinkedHashMap<>();

        public Builder() {
        }

        private Builder(AiStudioSettings source) {
            this.activeProviderId = source.activeProviderId;
            this.systemPrompt = source.systemPrompt;
            this.customInstructions = source.customInstructions;
            this.defaultTemperature = source.defaultTemperature;
            this.defaultMaxTokens = source.defaultMaxTokens;
            this.defaultTimeoutSeconds = source.defaultTimeoutSeconds;
            this.streamingByDefault = source.streamingByDefault;
            this.autoBackupBeforeEdit = source.autoBackupBeforeEdit;
            this.requireApprovalBeforeEdit = source.requireApprovalBeforeEdit;
            this.providerSelectionMode = source.getProviderSelectionMode();
            this.allowProviderFallback = source.allowProviderFallback;
            this.requireFallbackConfirmation = source.requireFallbackConfirmation;
            this.fallbackProviderIds = new java.util.ArrayList<>(source.getFallbackProviderIds());
            this.promptVariablesEnabled = source.promptVariablesEnabled;
            this.promptVariables = new java.util.LinkedHashMap<>(source.getPromptVariables());
        }

        public Builder activeProviderId(String activeProviderId) {
            this.activeProviderId = activeProviderId != null ? activeProviderId.trim() : "";
            return this;
        }

        public Builder systemPrompt(String systemPrompt) {
            this.systemPrompt = systemPrompt != null ? systemPrompt : "";
            return this;
        }

        public Builder customInstructions(String customInstructions) {
            this.customInstructions = customInstructions != null ? customInstructions : "";
            return this;
        }

        public Builder defaultTemperature(double defaultTemperature) {
            this.defaultTemperature = defaultTemperature;
            return this;
        }

        public Builder defaultMaxTokens(int defaultMaxTokens) {
            this.defaultMaxTokens = defaultMaxTokens;
            return this;
        }

        public Builder defaultTimeoutSeconds(int defaultTimeoutSeconds) {
            this.defaultTimeoutSeconds = defaultTimeoutSeconds;
            return this;
        }

        public Builder streamingByDefault(boolean streamingByDefault) {
            this.streamingByDefault = streamingByDefault;
            return this;
        }

        public Builder autoBackupBeforeEdit(boolean autoBackupBeforeEdit) {
            this.autoBackupBeforeEdit = autoBackupBeforeEdit;
            return this;
        }

        public Builder requireApprovalBeforeEdit(boolean requireApprovalBeforeEdit) {
            this.requireApprovalBeforeEdit = requireApprovalBeforeEdit;
            return this;
        }

        public Builder providerSelectionMode(String providerSelectionMode) {
            this.providerSelectionMode = providerSelectionMode != null ? providerSelectionMode.trim() : "MANUAL";
            return this;
        }

        public Builder allowProviderFallback(boolean allowProviderFallback) {
            this.allowProviderFallback = allowProviderFallback;
            return this;
        }

        public Builder requireFallbackConfirmation(boolean requireFallbackConfirmation) {
            this.requireFallbackConfirmation = requireFallbackConfirmation;
            return this;
        }

        public Builder fallbackProviderIds(java.util.List<String> fallbackProviderIds) {
            this.fallbackProviderIds = fallbackProviderIds != null
                    ? new java.util.ArrayList<>(fallbackProviderIds)
                    : new java.util.ArrayList<>();
            return this;
        }

        public Builder promptVariablesEnabled(boolean promptVariablesEnabled) {
            this.promptVariablesEnabled = promptVariablesEnabled;
            return this;
        }

        public Builder promptVariables(java.util.Map<String, String> promptVariables) {
            this.promptVariables = promptVariables != null
                    ? new java.util.LinkedHashMap<>(promptVariables)
                    : new java.util.LinkedHashMap<>();
            return this;
        }

        public AiStudioSettings build() {
            return new AiStudioSettings(this);
        }
    }
}
