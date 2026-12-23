package pro.sketchware.ai.model;

/**
 * Reasoning/thinking effort hint supported across reasoning-capable providers
 * (OpenAI o-series/GPT-5, DeepSeek Reasoner, Anthropic Claude thinking, Google Gemini thinkingConfig).
 */
public enum ReasoningEffort {
    DEFAULT("Default", ""),
    OFF("Off", "off"),
    LOW("Low", "low"),
    MEDIUM("Medium", "medium"),
    HIGH("High", "high");

    private final String displayName;
    private final String apiValue;

    ReasoningEffort(String displayName, String apiValue) {
        this.displayName = displayName;
        this.apiValue = apiValue;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getApiValue() {
        return apiValue;
    }
}
