package pro.sketchware.ai.project;

import android.os.Environment;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;

/**
 * Encapsulates filesystem roots for a Sketchware Pro project or isolated test workspace.
 */
public final class ProjectWorkspace {

    private final String projectId;
    private final File dataDir;
    @Nullable
    private final File projectMetadataFile;
    private final File backupDir;

    private ProjectWorkspace(@NonNull String projectId,
                             @NonNull File dataDir,
                             @Nullable File projectMetadataFile,
                             @NonNull File backupDir) {
        this.projectId = projectId;
        this.dataDir = dataDir;
        this.projectMetadataFile = projectMetadataFile;
        this.backupDir = backupDir;
    }

    @NonNull
    public static ProjectWorkspace forSketchwareProject(@NonNull String scId) {
        String cleanId = scId.trim();
        File ext = Environment.getExternalStorageDirectory();
        File dataDir = new File(ext, ".sketchware/data/" + cleanId);
        File metadataFile = new File(ext, ".sketchware/mysc/list/" + cleanId + "/project");
        File backupDir = new File(ext, ".sketchware/backups/ai_studio/" + cleanId);
        return new ProjectWorkspace(cleanId, dataDir, metadataFile, backupDir);
    }

    @NonNull
    public static ProjectWorkspace forDirectory(@NonNull String projectId,
                                                @NonNull File dataDir,
                                                @Nullable File projectMetadataFile,
                                                @NonNull File backupDir) {
        return new ProjectWorkspace(projectId.trim(), dataDir, projectMetadataFile, backupDir);
    }

    @NonNull
    public String getProjectId() {
        return projectId;
    }

    @NonNull
    public File getDataDir() {
        return dataDir;
    }

    @Nullable
    public File getProjectMetadataFile() {
        return projectMetadataFile;
    }

    @NonNull
    public File getBackupDir() {
        return backupDir;
    }
}
