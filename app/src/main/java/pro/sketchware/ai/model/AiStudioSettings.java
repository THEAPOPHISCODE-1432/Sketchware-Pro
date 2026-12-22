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

        public AiStudioSettings build() {
            return new AiStudioSettings(this);
        }
    }
}
