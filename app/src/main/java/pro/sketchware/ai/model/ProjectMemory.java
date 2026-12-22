package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Per-project persistent AI memory capturing architecture, structure, instructions,
 * and approved modification history while excluding sensitive credential material.
 */
public final class ProjectMemory {

    public static final class ApprovedModificationRecord {
        private final long timestampMs;
        private final String summary;
        private final List<String> affectedFiles;
        private final String backupFileName;

        public ApprovedModificationRecord(long timestampMs,
                                          @NonNull String summary,
                                          @NonNull List<String> affectedFiles,
                                          @NonNull String backupFileName) {
            this.timestampMs = timestampMs;
            this.summary = summary;
            this.affectedFiles = Collections.unmodifiableList(new ArrayList<>(affectedFiles));
            this.backupFileName = backupFileName;
        }

        public long getTimestampMs() {
            return timestampMs;
        }

        public String getSummary() {
            return summary;
        }

        public List<String> getAffectedFiles() {
            return affectedFiles;
        }

        public String getBackupFileName() {
            return backupFileName;
        }
    }

    private final String projectId;
    private final String architectureSummary;
    private final String packageName;
    private final List<String> activities;
    private final List<String> components;
    private final List<String> dependencies;
    private final List<String> layouts;
    private final String customInstructions;
    private final List<ApprovedModificationRecord> approvedModifications;
    private final long updatedAtMs;

    private ProjectMemory(Builder builder) {
        this.projectId = builder.projectId;
        this.architectureSummary = builder.architectureSummary;
        this.packageName = builder.packageName;
        this.activities = Collections.unmodifiableList(new ArrayList<>(builder.activities));
        this.components = Collections.unmodifiableList(new ArrayList<>(builder.components));
        this.dependencies = Collections.unmodifiableList(new ArrayList<>(builder.dependencies));
        this.layouts = Collections.unmodifiableList(new ArrayList<>(builder.layouts));
        this.customInstructions = builder.customInstructions;
        this.approvedModifications = Collections.unmodifiableList(new ArrayList<>(builder.approvedModifications));
        this.updatedAtMs = builder.updatedAtMs;
    }

    public String getProjectId() {
        return projectId;
    }

    public String getArchitectureSummary() {
        return architectureSummary;
    }

    public String getPackageName() {
        return packageName;
    }

    public List<String> getActivities() {
        return activities;
    }

    public List<String> getComponents() {
        return components;
    }

    public List<String> getDependencies() {
        return dependencies;
    }

    public List<String> getLayouts() {
        return layouts;
    }

    public String getCustomInstructions() {
        return customInstructions;
    }

    public List<ApprovedModificationRecord> getApprovedModifications() {
        return approvedModifications;
    }

    public long getUpdatedAtMs() {
        return updatedAtMs;
    }

    @NonNull
    public String toPromptBlock() {
        StringBuilder sb = new StringBuilder();
        sb.append("Project Memory (#").append(projectId).append("):\n");
        if (!packageName.isEmpty()) {
            sb.append("- Package: ").append(packageName).append('\n');
        }
        if (!architectureSummary.isEmpty()) {
            sb.append("- Architecture: ").append(architectureSummary).append('\n');
        }
        if (!activities.isEmpty()) {
            sb.append("- Activities: ").append(String.join(", ", activities)).append('\n');
        }
        if (!layouts.isEmpty()) {
            sb.append("- Layouts: ").append(String.join(", ", layouts)).append('\n');
        }
        if (!components.isEmpty()) {
            sb.append("- Components/Permissions: ").append(String.join(", ", components)).append('\n');
        }
        if (!dependencies.isEmpty()) {
            sb.append("- Dependencies: ").append(String.join(", ", dependencies)).append('\n');
        }
        if (!customInstructions.isEmpty()) {
            sb.append("- Project Instructions: ").append(customInstructions).append('\n');
        }
        if (!approvedModifications.isEmpty()) {
            sb.append("- Recent Approved Edits:\n");
            int start = Math.max(0, approvedModifications.size() - 5);
            for (int i = start; i < approvedModifications.size(); i++) {
                ApprovedModificationRecord rec = approvedModifications.get(i);
                sb.append("  * ").append(rec.getSummary())
                        .append(" [").append(String.join(", ", rec.getAffectedFiles())).append("]\n");
            }
        }
        return sb.toString().trim();
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String projectId;
        private String architectureSummary = "";
        private String packageName = "";
        private List<String> activities = new ArrayList<>();
        private List<String> components = new ArrayList<>();
        private List<String> dependencies = new ArrayList<>();
        private List<String> layouts = new ArrayList<>();
        private String customInstructions = "";
        private List<ApprovedModificationRecord> approvedModifications = new ArrayList<>();
        private long updatedAtMs = System.currentTimeMillis();

        public Builder(@NonNull String projectId) {
            this.projectId = projectId.trim();
        }

        private Builder(ProjectMemory source) {
            this.projectId = source.projectId;
            this.architectureSummary = source.architectureSummary;
            this.packageName = source.packageName;
            this.activities = new ArrayList<>(source.activities);
            this.components = new ArrayList<>(source.components);
            this.dependencies = new ArrayList<>(source.dependencies);
            this.layouts = new ArrayList<>(source.layouts);
            this.customInstructions = source.customInstructions;
            this.approvedModifications = new ArrayList<>(source.approvedModifications);
            this.updatedAtMs = source.updatedAtMs;
        }

        public Builder architectureSummary(String architectureSummary) {
            this.architectureSummary = architectureSummary != null ? architectureSummary.trim() : "";
            return this;
        }

        public Builder packageName(String packageName) {
            this.packageName = packageName != null ? packageName.trim() : "";
            return this;
        }

        public Builder activities(List<String> activities) {
            this.activities = activities != null ? new ArrayList<>(activities) : new ArrayList<>();
            return this;
        }

        public Builder components(List<String> components) {
            this.components = components != null ? new ArrayList<>(components) : new ArrayList<>();
            return this;
        }

        public Builder dependencies(List<String> dependencies) {
            this.dependencies = dependencies != null ? new ArrayList<>(dependencies) : new ArrayList<>();
            return this;
        }

        public Builder layouts(List<String> layouts) {
            this.layouts = layouts != null ? new ArrayList<>(layouts) : new ArrayList<>();
            return this;
        }

        public Builder customInstructions(String customInstructions) {
            this.customInstructions = customInstructions != null ? customInstructions.trim() : "";
            return this;
        }

        public Builder approvedModifications(List<ApprovedModificationRecord> records) {
            this.approvedModifications = records != null ? new ArrayList<>(records) : new ArrayList<>();
            return this;
        }

        public Builder updatedAtMs(long updatedAtMs) {
            this.updatedAtMs = updatedAtMs;
            return this;
        }

        public ProjectMemory build() {
            return new ProjectMemory(this);
        }
    }
}
