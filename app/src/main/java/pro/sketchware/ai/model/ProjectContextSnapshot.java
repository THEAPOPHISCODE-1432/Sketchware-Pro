package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Full non-sensitive snapshot of a scanned Sketchware Pro project workspace.
 */
public final class ProjectContextSnapshot {

    private final String projectId;
    private final String appName;
    private final String workspaceName;
    private final String packageName;
    private final String versionName;
    private final String versionCode;
    private final String minSdk;
    private final String targetSdk;
    private final boolean viewBindingEnabled;
    private final boolean bridgelessThemesEnabled;
    private final List<String> activities;
    private final List<String> layouts;
    private final List<String> libraries;
    private final List<String> permissions;
    private final List<String> imports;
    private final List<ProjectFileEntry> files;
    private final List<String> excludedSensitivePaths;
    private final boolean hasCompileError;

    private ProjectContextSnapshot(Builder builder) {
        this.projectId = builder.projectId;
        this.appName = builder.appName;
        this.workspaceName = builder.workspaceName;
        this.packageName = builder.packageName;
        this.versionName = builder.versionName;
        this.versionCode = builder.versionCode;
        this.minSdk = builder.minSdk;
        this.targetSdk = builder.targetSdk;
        this.viewBindingEnabled = builder.viewBindingEnabled;
        this.bridgelessThemesEnabled = builder.bridgelessThemesEnabled;
        this.activities = Collections.unmodifiableList(new ArrayList<>(builder.activities));
        this.layouts = Collections.unmodifiableList(new ArrayList<>(builder.layouts));
        this.libraries = Collections.unmodifiableList(new ArrayList<>(builder.libraries));
        this.permissions = Collections.unmodifiableList(new ArrayList<>(builder.permissions));
        this.imports = Collections.unmodifiableList(new ArrayList<>(builder.imports));
        this.files = Collections.unmodifiableList(new ArrayList<>(builder.files));
        this.excludedSensitivePaths = Collections.unmodifiableList(new ArrayList<>(builder.excludedSensitivePaths));
        this.hasCompileError = builder.hasCompileError;
    }

    public String getProjectId() {
        return projectId;
    }

    public String getAppName() {
        return appName;
    }

    public String getWorkspaceName() {
        return workspaceName;
    }

    public String getPackageName() {
        return packageName;
    }

    public String getVersionName() {
        return versionName;
    }

    public String getVersionCode() {
        return versionCode;
    }

    public String getMinSdk() {
        return minSdk;
    }

    public String getTargetSdk() {
        return targetSdk;
    }

    public boolean isViewBindingEnabled() {
        return viewBindingEnabled;
    }

    public boolean isBridgelessThemesEnabled() {
        return bridgelessThemesEnabled;
    }

    public List<String> getActivities() {
        return activities;
    }

    public List<String> getLayouts() {
        return layouts;
    }

    public List<String> getLibraries() {
        return libraries;
    }

    public List<String> getPermissions() {
        return permissions;
    }

    public List<String> getImports() {
        return imports;
    }

    public List<ProjectFileEntry> getFiles() {
        return files;
    }

    public List<String> getExcludedSensitivePaths() {
        return excludedSensitivePaths;
    }

    public boolean hasCompileError() {
        return hasCompileError;
    }

    @NonNull
    public String toPromptSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("Scanned Project Workspace (#").append(projectId).append("):\n");
        if (!appName.isEmpty()) sb.append("- App Name: ").append(appName).append('\n');
        if (!packageName.isEmpty()) sb.append("- Package: ").append(packageName).append('\n');
        sb.append("- SDK: minSdk=").append(minSdk).append(", targetSdk=").append(targetSdk)
                .append(", viewBinding=").append(viewBindingEnabled)
                .append(", bridgelessM3=").append(bridgelessThemesEnabled).append('\n');
        if (!activities.isEmpty()) {
            sb.append("- Activities: ").append(String.join(", ", activities)).append('\n');
        }
        if (!layouts.isEmpty()) {
            sb.append("- Layouts: ").append(String.join(", ", layouts)).append('\n');
        }
        if (!libraries.isEmpty()) {
            sb.append("- Local Libraries: ").append(String.join(", ", libraries)).append('\n');
        }
        if (!permissions.isEmpty()) {
            sb.append("- Permissions: ").append(String.join(", ", permissions)).append('\n');
        }
        if (!files.isEmpty()) {
            sb.append("- Editable Workspace Files (").append(files.size()).append("):");
            int limit = Math.min(40, files.size());
            for (int i = 0; i < limit; i++) {
                sb.append("\n  * ").append(files.get(i).getRelativePath());
            }
            if (files.size() > limit) {
                sb.append("\n  * ... (+").append(files.size() - limit).append(" more)");
            }
        }
        return sb.toString().trim();
    }

    public static final class Builder {
        private String projectId = "";
        private String appName = "";
        private String workspaceName = "";
        private String packageName = "";
        private String versionName = "";
        private String versionCode = "";
        private String minSdk = "21";
        private String targetSdk = "28";
        private boolean viewBindingEnabled = false;
        private boolean bridgelessThemesEnabled = false;
        private List<String> activities = new ArrayList<>();
        private List<String> layouts = new ArrayList<>();
        private List<String> libraries = new ArrayList<>();
        private List<String> permissions = new ArrayList<>();
        private List<String> imports = new ArrayList<>();
        private List<ProjectFileEntry> files = new ArrayList<>();
        private List<String> excludedSensitivePaths = new ArrayList<>();
        private boolean hasCompileError = false;

        public Builder projectId(String projectId) {
            this.projectId = projectId != null ? projectId.trim() : "";
            return this;
        }

        public Builder appName(String appName) {
            this.appName = appName != null ? appName.trim() : "";
            return this;
        }

        public Builder workspaceName(String workspaceName) {
            this.workspaceName = workspaceName != null ? workspaceName.trim() : "";
            return this;
        }

        public Builder packageName(String packageName) {
            this.packageName = packageName != null ? packageName.trim() : "";
            return this;
        }

        public Builder versionName(String versionName) {
            this.versionName = versionName != null ? versionName.trim() : "";
            return this;
        }

        public Builder versionCode(String versionCode) {
            this.versionCode = versionCode != null ? versionCode.trim() : "";
            return this;
        }

        public Builder minSdk(String minSdk) {
            this.minSdk = minSdk != null && !minSdk.trim().isEmpty() ? minSdk.trim() : "21";
            return this;
        }

        public Builder targetSdk(String targetSdk) {
            this.targetSdk = targetSdk != null && !targetSdk.trim().isEmpty() ? targetSdk.trim() : "28";
            return this;
        }

        public Builder viewBindingEnabled(boolean viewBindingEnabled) {
            this.viewBindingEnabled = viewBindingEnabled;
            return this;
        }

        public Builder bridgelessThemesEnabled(boolean bridgelessThemesEnabled) {
            this.bridgelessThemesEnabled = bridgelessThemesEnabled;
            return this;
        }

        public Builder activities(List<String> activities) {
            this.activities = activities != null ? new ArrayList<>(activities) : new ArrayList<>();
            return this;
        }

        public Builder layouts(List<String> layouts) {
            this.layouts = layouts != null ? new ArrayList<>(layouts) : new ArrayList<>();
            return this;
        }

        public Builder libraries(List<String> libraries) {
            this.libraries = libraries != null ? new ArrayList<>(libraries) : new ArrayList<>();
            return this;
        }

        public Builder permissions(List<String> permissions) {
            this.permissions = permissions != null ? new ArrayList<>(permissions) : new ArrayList<>();
            return this;
        }

        public Builder imports(List<String> imports) {
            this.imports = imports != null ? new ArrayList<>(imports) : new ArrayList<>();
            return this;
        }

        public Builder files(List<ProjectFileEntry> files) {
            this.files = files != null ? new ArrayList<>(files) : new ArrayList<>();
            return this;
        }

        public Builder excludedSensitivePaths(List<String> excludedSensitivePaths) {
            this.excludedSensitivePaths = excludedSensitivePaths != null
                    ? new ArrayList<>(excludedSensitivePaths)
                    : new ArrayList<>();
            return this;
        }

        public Builder hasCompileError(boolean hasCompileError) {
            this.hasCompileError = hasCompileError;
            return this;
        }

        public ProjectContextSnapshot build() {
            return new ProjectContextSnapshot(this);
        }
    }
}
