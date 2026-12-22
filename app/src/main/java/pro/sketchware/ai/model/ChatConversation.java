package pro.sketchware.ai.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Persistent multi-turn conversation scoped to either a Sketchware project ID or the global workspace.
 */
public final class ChatConversation {

    private final String id;
    private final String projectId;
    private final String title;
    private final AiGenerationMode mode;
    private final long createdAtMs;
    private final long updatedAtMs;
    private final List<ChatMessage> messages;

    private ChatConversation(Builder builder) {
        this.id = builder.id;
        this.projectId = builder.projectId;
        this.title = builder.title;
        this.mode = builder.mode;
        this.createdAtMs = builder.createdAtMs;
        this.updatedAtMs = builder.updatedAtMs;
        this.messages = Collections.unmodifiableList(new ArrayList<>(builder.messages));
    }

    public String getId() {
        return id;
    }

    public String getProjectId() {
        return projectId;
    }

    public String getTitle() {
        return title;
    }

    public AiGenerationMode getMode() {
        return mode;
    }

    public long getCreatedAtMs() {
        return createdAtMs;
    }

    public long getUpdatedAtMs() {
        return updatedAtMs;
    }

    public List<ChatMessage> getMessages() {
        return messages;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String id = UUID.randomUUID().toString();
        private String projectId = "";
        private String title = "New Conversation";
        private AiGenerationMode mode = AiGenerationMode.GENERAL_CHAT;
        private long createdAtMs = System.currentTimeMillis();
        private long updatedAtMs = System.currentTimeMillis();
        private List<ChatMessage> messages = new ArrayList<>();

        public Builder() {
        }

        private Builder(ChatConversation source) {
            this.id = source.id;
            this.projectId = source.projectId;
            this.title = source.title;
            this.mode = source.mode;
            this.createdAtMs = source.createdAtMs;
            this.updatedAtMs = source.updatedAtMs;
            this.messages = new ArrayList<>(source.messages);
        }

        public Builder id(String id) {
            this.id = id != null && !id.isEmpty() ? id : UUID.randomUUID().toString();
            return this;
        }

        public Builder projectId(String projectId) {
            this.projectId = projectId != null ? projectId.trim() : "";
            return this;
        }

        public Builder title(String title) {
            this.title = title != null && !title.trim().isEmpty() ? title.trim() : "New Conversation";
            return this;
        }

        public Builder mode(AiGenerationMode mode) {
            this.mode = mode != null ? mode : AiGenerationMode.GENERAL_CHAT;
            return this;
        }

        public Builder createdAtMs(long createdAtMs) {
            this.createdAtMs = createdAtMs;
            return this;
        }

        public Builder updatedAtMs(long updatedAtMs) {
            this.updatedAtMs = updatedAtMs;
            return this;
        }

        public Builder messages(List<ChatMessage> messages) {
            this.messages = messages != null ? new ArrayList<>(messages) : new ArrayList<>();
            return this;
        }

        public ChatConversation build() {
            return new ChatConversation(this);
        }
    }
}
