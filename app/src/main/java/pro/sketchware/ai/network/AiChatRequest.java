package pro.sketchware.ai.network;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import pro.sketchware.ai.model.AiToolDefinition;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ReasoningEffort;

/**
 * Immutable chat completion request payload sent across provider adapters.
 */
public final class AiChatRequest {

    private final List<ChatMessage> messages;
    private final List<AiToolDefinition> tools;
    private final String modelOverride;
    private final Double temperatureOverride;
    private final Integer maxTokensOverride;
    private final Boolean streamOverride;
    private final ReasoningEffort reasoningEffortOverride;

    private AiChatRequest(Builder builder) {
        this.messages = Collections.unmodifiableList(new ArrayList<>(builder.messages));
        this.tools = Collections.unmodifiableList(new ArrayList<>(builder.tools));
        this.modelOverride = builder.modelOverride;
        this.temperatureOverride = builder.temperatureOverride;
        this.maxTokensOverride = builder.maxTokensOverride;
        this.streamOverride = builder.streamOverride;
        this.reasoningEffortOverride = builder.reasoningEffortOverride;
    }

    public List<ChatMessage> getMessages() {
        return messages;
    }

    public List<AiToolDefinition> getTools() {
        return tools;
    }

    @Nullable
    public String getModelOverride() {
        return modelOverride;
    }

    @Nullable
    public Double getTemperatureOverride() {
        return temperatureOverride;
    }

    @Nullable
    public Integer getMaxTokensOverride() {
        return maxTokensOverride;
    }

    @Nullable
    public Boolean getStreamOverride() {
        return streamOverride;
    }

    @Nullable
    public ReasoningEffort getReasoningEffortOverride() {
        return reasoningEffortOverride;
    }

    public static final class Builder {
        private List<ChatMessage> messages = new ArrayList<>();
        private List<AiToolDefinition> tools = new ArrayList<>();
        private String modelOverride;
        private Double temperatureOverride;
        private Integer maxTokensOverride;
        private Boolean streamOverride;
        private ReasoningEffort reasoningEffortOverride;

        public Builder messages(@NonNull List<ChatMessage> messages) {
            this.messages = new ArrayList<>(messages);
            return this;
        }

        public Builder tools(@Nullable List<AiToolDefinition> tools) {
            this.tools = tools != null ? new ArrayList<>(tools) : new ArrayList<>();
            return this;
        }

        public Builder modelOverride(@Nullable String modelOverride) {
            this.modelOverride = modelOverride != null && !modelOverride.trim().isEmpty()
                    ? modelOverride.trim() : null;
            return this;
        }

        public Builder temperatureOverride(@Nullable Double temperatureOverride) {
            this.temperatureOverride = temperatureOverride;
            return this;
        }

        public Builder maxTokensOverride(@Nullable Integer maxTokensOverride) {
            this.maxTokensOverride = maxTokensOverride;
            return this;
        }

        public Builder streamOverride(@Nullable Boolean streamOverride) {
            this.streamOverride = streamOverride;
            return this;
        }

        public Builder reasoningEffortOverride(@Nullable ReasoningEffort reasoningEffortOverride) {
            this.reasoningEffortOverride = reasoningEffortOverride;
            return this;
        }

        public AiChatRequest build() {
            if (messages.isEmpty()) {
                throw new IllegalArgumentException("Chat request must contain at least one message");
            }
            return new AiChatRequest(this);
        }
    }
}
