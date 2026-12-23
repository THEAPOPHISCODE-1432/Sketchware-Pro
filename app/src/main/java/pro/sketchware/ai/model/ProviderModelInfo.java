package pro.sketchware.ai.model;

import java.util.Collections;
import java.util.List;

import androidx.annotation.NonNull;

/**
 * Normalized model descriptor with capability inspection flags across OpenAI, OpenRouter,
 * Anthropic Claude, Google Gemini/Antigravity, Ollama, and Custom endpoints.
 */
public final class ProviderModelInfo {

    private final String id;
    private final String displayName;
    private final ProviderType providerType;
    private final boolean supportsStreaming;
    private final boolean supportsTools;
    private final boolean supportsVision;
    private final int contextWindow;
    private final int maxOutputTokens;
    private final boolean supportsReasoning;
    private final List<String> supportedEfforts;
    private final String detectedSource;
    private final String description;

    public ProviderModelInfo(@NonNull String id,
                             @NonNull String displayName,
                             @NonNull ProviderType providerType,
                             boolean supportsStreaming,
                             boolean supportsTools,
                             boolean supportsVision,
                             int contextWindow,
                             @NonNull String description) {
        this(id, displayName, providerType, supportsStreaming, supportsTools, supportsVision,
                contextWindow, 0, false, Collections.emptyList(), "curated", description);
    }

    public ProviderModelInfo(@NonNull String id,
                             @NonNull String displayName,
                             @NonNull ProviderType providerType,
                             boolean supportsStreaming,
                             boolean supportsTools,
                             boolean supportsVision,
                             int contextWindow,
                             int maxOutputTokens,
                             boolean supportsReasoning,
                             @NonNull List<String> supportedEfforts,
                             @NonNull String detectedSource,
                             @NonNull String description) {
        this.id = id;
        this.displayName = displayName;
        this.providerType = providerType;
        this.supportsStreaming = supportsStreaming;
        this.supportsTools = supportsTools;
        this.supportsVision = supportsVision;
        this.contextWindow = contextWindow;
        this.maxOutputTokens = maxOutputTokens;
        this.supportsReasoning = supportsReasoning;
        this.supportedEfforts = Collections.unmodifiableList(new java.util.ArrayList<>(supportedEfforts));
        this.detectedSource = detectedSource;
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

    public int getMaxOutputTokens() {
        return maxOutputTokens;
    }

    public boolean isSupportsReasoning() {
        return supportsReasoning;
    }

    public List<String> getSupportedEfforts() {
        return supportedEfforts;
    }

    public String getDetectedSource() {
        return detectedSource;
    }

    public String getDescription() {
        return description;
    }

    @NonNull
    public String formatCapabilitySummary() {
        StringBuilder sb = new StringBuilder();
        if (contextWindow >= 1_000_000) {
            sb.append((contextWindow / 1_000_000)).append("M ctx");
        } else if (contextWindow >= 1000) {
            sb.append((contextWindow / 1000)).append("K ctx");
        }
        if (supportsReasoning) {
            if (sb.length() > 0) sb.append(" • ");
            sb.append("Reasoning");
        }
        if (supportsVision) {
            if (sb.length() > 0) sb.append(" • ");
            sb.append("Vision");
        }
        if (supportsTools) {
            if (sb.length() > 0) sb.append(" • ");
            sb.append("Tools");
        } else {
            if (sb.length() > 0) sb.append(" • ");
            sb.append("No Tools");
        }
        return sb.length() > 0 ? sb.toString() : "Standard chat";
    }
}
