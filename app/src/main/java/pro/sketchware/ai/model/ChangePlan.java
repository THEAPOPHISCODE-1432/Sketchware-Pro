package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Collection of proposed file edits generated for a Sketchware project awaiting user approval.
 */
public final class ChangePlan {

    private final String planId;
    private final String projectId;
    private final String title;
    private final String summary;
    private final long createdAtMs;
    private final List<FileChangeProposal> proposals;
    private final String backupPath;
    private final boolean applied;
    private final List<String> validationReport;

    private ChangePlan(Builder builder) {
        this.planId = builder.planId;
        this.projectId = builder.projectId;
        this.title = builder.title;
        this.summary = builder.summary;
        this.createdAtMs = builder.createdAtMs;
        this.proposals = Collections.unmodifiableList(new ArrayList<>(builder.proposals));
        this.backupPath = builder.backupPath;
        this.applied = builder.applied;
        this.validationReport = Collections.unmodifiableList(new ArrayList<>(builder.validationReport));
    }

    public String getPlanId() {
        return planId;
    }

    public String getProjectId() {
        return projectId;
    }

    public String getTitle() {
        return title;
    }

    public String getSummary() {
        return summary;
    }

    public long getCreatedAtMs() {
        return createdAtMs;
    }

    public List<FileChangeProposal> getProposals() {
        return proposals;
    }

    public String getBackupPath() {
        return backupPath;
    }

    public boolean isApplied() {
        return applied;
    }

    public List<String> getValidationReport() {
        return validationReport;
    }

    public int countByState(@NonNull FileChangeProposal.ApprovalState state) {
        int count = 0;
        for (FileChangeProposal proposal : proposals) {
            if (proposal.getApprovalState() == state) {
                count++;
            }
        }
        return count;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String planId = UUID.randomUUID().toString();
        private String projectId;
        private String title = "Proposed Project Changes";
        private String summary = "";
        private long createdAtMs = System.currentTimeMillis();
        private List<FileChangeProposal> proposals = new ArrayList<>();
        private String backupPath = "";
        private boolean applied = false;
        private List<String> validationReport = new ArrayList<>();

        public Builder(@NonNull String projectId) {
            this.projectId = projectId;
        }

        private Builder(ChangePlan src) {
            this.planId = src.planId;
            this.projectId = src.projectId;
            this.title = src.title;
            this.summary = src.summary;
            this.createdAtMs = src.createdAtMs;
            this.proposals = new ArrayList<>(src.proposals);
            this.backupPath = src.backupPath;
            this.applied = src.applied;
            this.validationReport = new ArrayList<>(src.validationReport);
        }

        public Builder planId(String planId) {
            this.planId = planId != null && !planId.isEmpty() ? planId : UUID.randomUUID().toString();
            return this;
        }

        public Builder projectId(String projectId) {
            this.projectId = projectId != null ? projectId : "";
            return this;
        }

        public Builder title(String title) {
            this.title = title != null && !title.trim().isEmpty() ? title.trim() : "Proposed Project Changes";
            return this;
        }

        public Builder summary(String summary) {
            this.summary = summary != null ? summary.trim() : "";
            return this;
        }

        public Builder createdAtMs(long createdAtMs) {
            this.createdAtMs = createdAtMs;
            return this;
        }

        public Builder proposals(List<FileChangeProposal> proposals) {
            this.proposals = proposals != null ? new ArrayList<>(proposals) : new ArrayList<>();
            return this;
        }

        public Builder backupPath(String backupPath) {
            this.backupPath = backupPath != null ? backupPath : "";
            return this;
        }

        public Builder applied(boolean applied) {
            this.applied = applied;
            return this;
        }

        public Builder validationReport(List<String> validationReport) {
            this.validationReport = validationReport != null ? new ArrayList<>(validationReport) : new ArrayList<>();
            return this;
        }

        public ChangePlan build() {
            return new ChangePlan(this);
        }
    }
}
