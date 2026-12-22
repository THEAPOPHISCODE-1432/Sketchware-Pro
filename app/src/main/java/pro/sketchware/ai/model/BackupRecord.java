package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

/**
 * Metadata for an automated or manual ZIP backup snapshot of a Sketchware project.
 */
public final class BackupRecord {

    private final String fileName;
    private final String absolutePath;
    private final long createdAtMs;
    private final long sizeBytes;
    private final int fileCount;

    public BackupRecord(@NonNull String fileName,
                        @NonNull String absolutePath,
                        long createdAtMs,
                        long sizeBytes,
                        int fileCount) {
        this.fileName = fileName;
        this.absolutePath = absolutePath;
        this.createdAtMs = createdAtMs;
        this.sizeBytes = sizeBytes;
        this.fileCount = fileCount;
    }

    @NonNull
    public String getFileName() {
        return fileName;
    }

    @NonNull
    public String getAbsolutePath() {
        return absolutePath;
    }

    public long getCreatedAtMs() {
        return createdAtMs;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public int getFileCount() {
        return fileCount;
    }
}
