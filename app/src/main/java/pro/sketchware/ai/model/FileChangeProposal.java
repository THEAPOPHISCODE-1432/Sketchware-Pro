package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.UUID;

/**
 * Single proposed file operation inside a {@link ChangePlan}, with unified diff and per-file approval state.
 */
public final class FileChangeProposal {

    public enum Action {
        CREATE,
        MODIFY,
        DELETE,
        RENAME
    }

    public enum ApprovalState {
        PENDING,
        APPROVED,
        REJECTED
    }

    private final String id;
    private final Action action;
    private final String relativePath;
    private final String targetRelativePath;
    private final String reason;
    private final String originalContent;
    private final String proposedContent;
    private final String unifiedDiff;
    private final int addedLines;
    private final int removedLines;
    private final ApprovalState approvalState;

    private FileChangeProposal(Builder builder) {
        this.id = builder.id;
        this.action = builder.action;
        this.relativePath = builder.relativePath;
        this.targetRelativePath = builder.targetRelativePath;
        this.reason = builder.reason;
        this.originalContent = builder.originalContent;
        this.proposedContent = builder.proposedContent;
        this.unifiedDiff = builder.unifiedDiff;
        this.addedLines = builder.addedLines;
        this.removedLines = builder.removedLines;
        this.approvalState = builder.approvalState;
    }

    public String getId() {
        return id;
    }

    public Action getAction() {
        return action;
    }

    public String getRelativePath() {
        return relativePath;
    }

    public String getTargetRelativePath() {
        return targetRelativePath;
    }

    public String getReason() {
        return reason;
    }

    public String getOriginalContent() {
        return originalContent;
    }

    public String getProposedContent() {
        return proposedContent;
    }

    public String getUnifiedDiff() {
        return unifiedDiff;
    }

    public int getAddedLines() {
        return addedLines;
    }

    public int getRemovedLines() {
        return removedLines;
    }

    public ApprovalState getApprovalState() {
        return approvalState;
    }

    public String getDisplayPath() {
        if (action == Action.RENAME && !targetRelativePath.isEmpty()) {
            return relativePath + " -> " + targetRelativePath;
        }
        return relativePath;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String id = UUID.randomUUID().toString();
        private Action action;
        private String relativePath;
        private String targetRelativePath = "";
        private String reason = "";
        private String originalContent = "";
        private String proposedContent = "";
        private String unifiedDiff = "";
        private int addedLines = 0;
        private int removedLines = 0;
        private ApprovalState approvalState = ApprovalState.PENDING;

        public Builder(@NonNull Action action, @NonNull String relativePath) {
            this.action = action;
            this.relativePath = relativePath;
        }

        private Builder(FileChangeProposal src) {
            this.id = src.id;
            this.action = src.action;
            this.relativePath = src.relativePath;
            this.targetRelativePath = src.targetRelativePath;
            this.reason = src.reason;
            this.originalContent = src.originalContent;
            this.proposedContent = src.proposedContent;
            this.unifiedDiff = src.unifiedDiff;
            this.addedLines = src.addedLines;
            this.removedLines = src.removedLines;
            this.approvalState = src.approvalState;
        }

        public Builder id(String id) {
            this.id = id != null && !id.isEmpty() ? id : UUID.randomUUID().toString();
            return this;
        }

        public Builder action(Action action) {
            this.action = action != null ? action : Action.MODIFY;
            return this;
        }

        public Builder relativePath(String relativePath) {
            this.relativePath = relativePath != null ? relativePath : "";
            return this;
        }

        public Builder targetRelativePath(String targetRelativePath) {
            this.targetRelativePath = targetRelativePath != null ? targetRelativePath : "";
            return this;
        }

        public Builder reason(String reason) {
            this.reason = reason != null ? reason.trim() : "";
            return this;
        }

        public Builder originalContent(String originalContent) {
            this.originalContent = originalContent != null ? originalContent : "";
            return this;
        }

        public Builder proposedContent(String proposedContent) {
            this.proposedContent = proposedContent != null ? proposedContent : "";
            return this;
        }

        public Builder unifiedDiff(String unifiedDiff) {
            this.unifiedDiff = unifiedDiff != null ? unifiedDiff : "";
            return this;
        }

        public Builder addedLines(int addedLines) {
            this.addedLines = addedLines;
            return this;
        }

        public Builder removedLines(int removedLines) {
            this.removedLines = removedLines;
            return this;
        }

        public Builder approvalState(ApprovalState approvalState) {
            this.approvalState = approvalState != null ? approvalState : ApprovalState.PENDING;
            return this;
        }

        public FileChangeProposal build() {
            return new FileChangeProposal(this);
        }
    }
}
