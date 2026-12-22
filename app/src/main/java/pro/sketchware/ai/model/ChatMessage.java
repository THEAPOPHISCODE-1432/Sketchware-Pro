package pro.sketchware.ai.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Immutable chat message model supporting multi-turn conversation, streaming status, and tool calls.
 */
public final class ChatMessage {

    public enum Role {
        SYSTEM,
        USER,
        ASSISTANT,
        TOOL;

        public String toApiRole() {
            return switch (this) {
                case SYSTEM -> "system";
                case USER -> "user";
                case ASSISTANT -> "assistant";
                case TOOL -> "tool";
            };
        }
    }

    public enum Status {
        COMPLETE,
        STREAMING,
        CANCELLED,
        ERROR
    }

    private final String id;
    private final Role role;
    private final String content;
    private final List<ToolCallRequest> toolCalls;
    private final String toolCallId;
    private final String toolName;
    private final long createdAtMs;
    private final Status status;
    private final String errorMessage;
    private final String modelId;

    private ChatMessage(Builder builder) {
        this.id = builder.id;
        this.role = builder.role;
        this.content = builder.content;
        this.toolCalls = Collections.unmodifiableList(new ArrayList<>(builder.toolCalls));
        this.toolCallId = builder.toolCallId;
        this.toolName = builder.toolName;
        this.createdAtMs = builder.createdAtMs;
        this.status = builder.status;
        this.errorMessage = builder.errorMessage;
        this.modelId = builder.modelId;
    }

    public static ChatMessage user(String content) {
        return new Builder(Role.USER, content).build();
    }

    public static ChatMessage system(String content) {
        return new Builder(Role.SYSTEM, content).build();
    }

    public static ChatMessage assistant(String content) {
        return new Builder(Role.ASSISTANT, content).build();
    }

    public String getId() {
        return id;
    }

    public Role getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public List<ToolCallRequest> getToolCalls() {
        return toolCalls;
    }

    public String getToolCallId() {
        return toolCallId;
    }

    public String getToolName() {
        return toolName;
    }

    public long getCreatedAtMs() {
        return createdAtMs;
    }

    public Status getStatus() {
        return status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public String getModelId() {
        return modelId;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String id = UUID.randomUUID().toString();
        private Role role;
        private String content;
        private List<ToolCallRequest> toolCalls = new ArrayList<>();
        private String toolCallId = "";
        private String toolName = "";
        private long createdAtMs = System.currentTimeMillis();
        private Status status = Status.COMPLETE;
        private String errorMessage = "";
        private String modelId = "";

        public Builder(Role role, String content) {
            this.role = role != null ? role : Role.USER;
            this.content = content != null ? content : "";
        }

        private Builder(ChatMessage source) {
            this.id = source.id;
            this.role = source.role;
            this.content = source.content;
            this.toolCalls = new ArrayList<>(source.toolCalls);
            this.toolCallId = source.toolCallId;
            this.toolName = source.toolName;
            this.createdAtMs = source.createdAtMs;
            this.status = source.status;
            this.errorMessage = source.errorMessage;
            this.modelId = source.modelId;
        }

        public Builder id(String id) {
            this.id = id != null && !id.isEmpty() ? id : UUID.randomUUID().toString();
            return this;
        }

        public Builder role(Role role) {
            this.role = role != null ? role : Role.USER;
            return this;
        }

        public Builder content(String content) {
            this.content = content != null ? content : "";
            return this;
        }

        public Builder toolCalls(List<ToolCallRequest> toolCalls) {
            this.toolCalls = toolCalls != null ? new ArrayList<>(toolCalls) : new ArrayList<>();
            return this;
        }

        public Builder toolCallId(String toolCallId) {
            this.toolCallId = toolCallId != null ? toolCallId : "";
            return this;
        }

        public Builder toolName(String toolName) {
            this.toolName = toolName != null ? toolName : "";
            return this;
        }

        public Builder createdAtMs(long createdAtMs) {
            this.createdAtMs = createdAtMs;
            return this;
        }

        public Builder status(Status status) {
            this.status = status != null ? status : Status.COMPLETE;
            return this;
        }

        public Builder errorMessage(String errorMessage) {
            this.errorMessage = errorMessage != null ? errorMessage : "";
            return this;
        }

        public Builder modelId(String modelId) {
            this.modelId = modelId != null ? modelId : "";
            return this;
        }

        public ChatMessage build() {
            return new ChatMessage(this);
        }
    }
}
