package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

/**
 * Normalized model descriptor across OpenAI, Anthropic, Google Gemini/Antigravity, and GitHub adapters.
 */
public final class ProviderModelInfo {

    private final String id;
    private final String displayName;
    private final ProviderType providerType;
    private final boolean supportsStreaming;
    private final boolean supportsTools;
    private final boolean supportsVision;
    private final int contextWindow;
    private final String description;

    public ProviderModelInfo(@NonNull String id,
                             @NonNull String displayName,
                             @NonNull ProviderType providerType,
                             boolean supportsStreaming,
                             boolean supportsTools,
                             boolean supportsVision,
                             int contextWindow,
                             @NonNull String description) {
        this.id = id;
        this.displayName = displayName;
        this.providerType = providerType;
        this.supportsStreaming = supportsStreaming;
        this.supportsTools = supportsTools;
        this.supportsVision = supportsVision;
        this.contextWindow = contextWindow;
        this.description = description;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public ProviderType getProviderType() {
        return providerType;
    }

    public boolean isSupportsStreaming() {
        return supportsStreaming;
    }

    public boolean isSupportsTools() {
        return supportsTools;
    }

    public boolean isSupportsVision() {
        return supportsVision;
    }

    public int getContextWindow() {
        return contextWindow;
    }

    public String getDescription() {
        return description;
    }
}
