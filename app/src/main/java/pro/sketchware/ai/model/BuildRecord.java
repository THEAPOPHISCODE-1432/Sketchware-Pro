package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.UUID;

/**
 * Persisted audit record of a single project compilation run.
 */
public final class BuildRecord {

    private final String id;
    private final String projectId;
    private final BuildType buildType;
    private final BuildStatus status;
    private final String versionName;
    private final String versionCode;
    private final long startedAtMs;
    private final long durationMs;
    private final String outputPath;
    private final String summaryMessage;
    private final String logSnippet;

    private BuildRecord(Builder builder) {
        this.id = builder.id;
        this.projectId = builder.projectId;
        this.buildType = builder.buildType;
        this.status = builder.status;
        this.versionName = builder.versionName;
        this.versionCode = builder.versionCode;
        this.startedAtMs = builder.startedAtMs;
        this.durationMs = builder.durationMs;
        this.outputPath = builder.outputPath;
        this.summaryMessage = builder.summaryMessage;
        this.logSnippet = builder.logSnippet;
    }

    @NonNull
    public String getId() {
        return id;
    }

    @NonNull
    public String getProjectId() {
        return projectId;
    }

    @NonNull
    public BuildType getBuildType() {
        return buildType;
    }

    @NonNull
    public BuildStatus getStatus() {
        return status;
    }

    @NonNull
    public String getVersionName() {
        return versionName;
    }

    @NonNull
    public String getVersionCode() {
        return versionCode;
    }

    public long getStartedAtMs() {
        return startedAtMs;
    }

    public long getDurationMs() {
        return durationMs;
    }

    @NonNull
    public String getOutputPath() {
        return outputPath;
    }

    @NonNull
    public String getSummaryMessage() {
        return summaryMessage;
    }

    @NonNull
    public String getLogSnippet() {
        return logSnippet;
    }

    public static final class Builder {
        private String id = UUID.randomUUID().toString();
        private String projectId;
        private BuildType buildType = BuildType.DEBUG_APK;
        private BuildStatus status = BuildStatus.SUCCESS;
        private String versionName = "1.0";
        private String versionCode = "1";
        private long startedAtMs = System.currentTimeMillis();
        private long durationMs = 0L;
        private String outputPath = "";
        private String summaryMessage = "";
        private String logSnippet = "";

        public Builder(@NonNull String projectId) {
            this.projectId = projectId.trim();
        }

        public Builder id(String id) {
            this.id = id != null && !id.isEmpty() ? id : UUID.randomUUID().toString();
            return this;
        }

        public Builder buildType(BuildType buildType) {
            this.buildType = buildType != null ? buildType : BuildType.DEBUG_APK;
            return this;
        }

        public Builder status(BuildStatus status) {
            this.status = status != null ? status : BuildStatus.FAILED;
            return this;
        }

        public Builder versionName(String versionName) {
            this.versionName = versionName != null ? versionName : "";
            return this;
        }

        public Builder versionCode(String versionCode) {
            this.versionCode = versionCode != null ? versionCode : "";
            return this;
        }

        public Builder startedAtMs(long startedAtMs) {
            this.startedAtMs = startedAtMs;
            return this;
        }

        public Builder durationMs(long durationMs) {
            this.durationMs = Math.max(0L, durationMs);
            return this;
        }

        public Builder outputPath(String outputPath) {
            this.outputPath = outputPath != null ? outputPath : "";
            return this;
        }

        public Builder summaryMessage(String summaryMessage) {
            this.summaryMessage = summaryMessage != null ? summaryMessage : "";
            return this;
        }

        public Builder logSnippet(String logSnippet) {
            this.logSnippet = logSnippet != null ? logSnippet : "";
            return this;
        }

        public BuildRecord build() {
            return new BuildRecord(this);
        }
    }
}
