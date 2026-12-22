package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

/**
 * Metadata for a single file inside a Sketchware Pro project workspace.
 */
public final class ProjectFileEntry {

    private final String relativePath;
    private final ProjectFileCategory category;
    private final long sizeBytes;
    private final long lastModifiedMs;
    private final boolean readable;
    private final boolean editable;
    private final boolean excludedSensitive;

    public ProjectFileEntry(@NonNull String relativePath,
                            @NonNull ProjectFileCategory category,
                            long sizeBytes,
                            long lastModifiedMs,
                            boolean readable,
                            boolean editable,
                            boolean excludedSensitive) {
        this.relativePath = relativePath;
        this.category = category;
        this.sizeBytes = sizeBytes;
        this.lastModifiedMs = lastModifiedMs;
        this.readable = readable;
        this.editable = editable;
        this.excludedSensitive = excludedSensitive;
    }

    @NonNull
    public String getRelativePath() {
        return relativePath;
    }

    @NonNull
    public ProjectFileCategory getCategory() {
        return category;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public long getLastModifiedMs() {
        return lastModifiedMs;
    }

    public boolean isReadable() {
        return readable;
    }

    public boolean isEditable() {
        return editable;
    }

    public boolean isExcludedSensitive() {
        return excludedSensitive;
    }

    @NonNull
    public String getFileName() {
        int idx = relativePath.lastIndexOf('/');
        return idx >= 0 && idx + 1 < relativePath.length()
                ? relativePath.substring(idx + 1)
                : relativePath;
    }
}
