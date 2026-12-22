package pro.sketchware.ai.prompt;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

import a.a.a.MapUtils;
import a.a.a.lC;
import mod.hey.studios.project.ProjectSettings;
import mod.jbk.diagnostic.CompileErrorSaver;
import pro.sketchware.utility.FilePathUtil;
import pro.sketchware.utility.FileResConfig;

/**
 * Reads a non-sensitive summary of a Sketchware Pro project for AI context awareness.
 * Never reads or includes API keys, keystore files, or Firebase secret credentials.
 */
public final class ProjectSummaryReader {

    public interface SummarySource {
        @Nullable
        ProjectSummary readSummary(@Nullable String projectId);
    }

    public static final class ProjectSummary {
        public final String projectId;
        public final String workspaceName;
        public final String appName;
        public final String packageName;
        public final String versionName;
        public final String minSdk;
        public final String targetSdk;
        public final boolean viewBindingEnabled;
        public final List<String> customJavaFiles;
        public final List<String> permissions;
        public final boolean hasRecentCompileError;

        public ProjectSummary(String projectId, String workspaceName, String appName,
                              String packageName, String versionName, String minSdk,
                              String targetSdk, boolean viewBindingEnabled,
                              List<String> customJavaFiles, List<String> permissions,
                              boolean hasRecentCompileError) {
            this.projectId = projectId != null ? projectId : "";
            this.workspaceName = workspaceName != null ? workspaceName : "";
            this.appName = appName != null ? appName : "";
            this.packageName = packageName != null ? packageName : "";
            this.versionName = versionName != null ? versionName : "";
            this.minSdk = minSdk != null ? minSdk : "21";
            this.targetSdk = targetSdk != null ? targetSdk : "28";
            this.viewBindingEnabled = viewBindingEnabled;
            this.customJavaFiles = customJavaFiles != null
                    ? Collections.unmodifiableList(new ArrayList<>(customJavaFiles))
                    : Collections.emptyList();
            this.permissions = permissions != null
                    ? Collections.unmodifiableList(new ArrayList<>(permissions))
                    : Collections.emptyList();
            this.hasRecentCompileError = hasRecentCompileError;
        }

        public String toPromptBlock() {
            StringBuilder sb = new StringBuilder();
            sb.append("Active Sketchware Project:\n");
            sb.append("- Project ID: ").append(projectId).append('\n');
            if (!appName.isEmpty()) sb.append("- App Name: ").append(appName).append('\n');
            if (!workspaceName.isEmpty()) sb.append("- Workspace Name: ").append(workspaceName).append('\n');
            if (!packageName.isEmpty()) sb.append("- Package Name: ").append(packageName).append('\n');
            if (!versionName.isEmpty()) sb.append("- Version: ").append(versionName).append('\n');
            sb.append("- SDK: minSdk=").append(minSdk).append(", targetSdk=").append(targetSdk)
                    .append(", viewBinding=").append(viewBindingEnabled).append('\n');
            if (!customJavaFiles.isEmpty()) {
                sb.append("- Custom Java/Kotlin files (").append(customJavaFiles.size()).append("): ")
                        .append(String.join(", ", customJavaFiles.subList(0, Math.min(15, customJavaFiles.size()))))
                        .append('\n');
            }
            if (!permissions.isEmpty()) {
                sb.append("- Declared permissions (").append(permissions.size()).append("): ")
                        .append(String.join(", ", permissions.subList(0, Math.min(12, permissions.size()))))
                        .append('\n');
            }
            if (hasRecentCompileError) {
                sb.append("- Last compile log exists (errors recorded).\n");
            }
            return sb.toString().trim();
        }
    }

    public static final class SketchwareSummarySource implements SummarySource {
        @Override
        @Nullable
        public ProjectSummary readSummary(@Nullable String projectId) {
            if (projectId == null || projectId.trim().isEmpty()) {
                return null;
            }
            String scId = projectId.trim();
            HashMap<String, Object> metadata = lC.b(scId);
            if (metadata == null) {
                return null;
            }

            String wsName = MapUtils.c(metadata, "my_ws_name");
            String appName = MapUtils.c(metadata, "my_app_name");
            String pkgName = MapUtils.c(metadata, "my_sc_pkg_name");
            String verName = MapUtils.c(metadata, "sc_ver_name");

            ProjectSettings settings = new ProjectSettings(scId);
            String minSdk = settings.getValue(ProjectSettings.SETTING_MINIMUM_SDK_VERSION, "21");
            String targetSdk = settings.getValue(ProjectSettings.SETTING_TARGET_SDK_VERSION, "28");
            boolean viewBinding = ProjectSettings.SETTING_GENERIC_VALUE_TRUE.equals(
                    settings.getValue(ProjectSettings.SETTING_ENABLE_VIEWBINDING,
                            ProjectSettings.SETTING_GENERIC_VALUE_FALSE));

            FilePathUtil fpu = new FilePathUtil();
            List<String> javaNames = listFileNames(new File(fpu.getPathJava(scId)), 20);
            FileResConfig frc = new FileResConfig(scId);
            List<String> permissions = frc.getPermissionList() != null
                    ? new ArrayList<>(frc.getPermissionList())
                    : Collections.emptyList();
            boolean hasCompileError = new CompileErrorSaver(scId).logFileExists();

            return new ProjectSummary(scId, wsName, appName, pkgName, verName, minSdk,
                    targetSdk, viewBinding, javaNames, permissions, hasCompileError);
        }

        private static List<String> listFileNames(@NonNull File dir, int limit) {
            List<String> out = new ArrayList<>();
            collectFiles(dir, dir, out, limit);
            return out;
        }

        private static void collectFiles(File root, File current, List<String> out, int limit) {
            if (out.size() >= limit || !current.isDirectory()) return;
            File[] children = current.listFiles();
            if (children == null) return;
            for (File child : children) {
                if (out.size() >= limit) return;
                if (child.isDirectory()) {
                    collectFiles(root, child, out, limit);
                } else {
                    String rel = root.toURI().relativize(child.toURI()).getPath();
                    out.add(rel);
                }
            }
        }
    }
}
