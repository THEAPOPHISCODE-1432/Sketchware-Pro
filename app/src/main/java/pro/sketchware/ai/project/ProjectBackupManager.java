package pro.sketchware.ai.project;

import androidx.annotation.NonNull;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import pro.sketchware.ai.model.BackupRecord;

/**
 * Creates and restores ZIP backups of Sketchware project workspaces with Zip-slip containment.
 */
public final class ProjectBackupManager {

    private static final String ENTRY_DATA_PREFIX = "data/";
    private static final String ENTRY_PROJECT_METADATA = "project";

    public static final class RestoreResult {
        public final boolean success;
        public final int restoredFilesCount;
        public final String message;

        public RestoreResult(boolean success, int restoredFilesCount, @NonNull String message) {
            this.success = success;
            this.restoredFilesCount = restoredFilesCount;
            this.message = message;
        }
    }

    @NonNull
    public BackupRecord createBackup(@NonNull ProjectWorkspace workspace, @NonNull String label)
            throws IOException {
        File backupDir = workspace.getBackupDir();
        if (!backupDir.exists() && !backupDir.mkdirs()) {
            throw new IOException("Unable to create backup directory: " + backupDir.getAbsolutePath());
        }

        String safeLabel = label.replaceAll("[^A-Za-z0-9_\\-]", "_");
        if (safeLabel.isEmpty()) {
            safeLabel = "edit";
        }
        if (safeLabel.length() > 24) {
            safeLabel = safeLabel.substring(0, 24);
        }
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
        String zipName = "backup_" + workspace.getProjectId() + "_" + timestamp + "_" + safeLabel + ".zip";
        File outZip = new File(backupDir, zipName);

        int[] count = new int[1];
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(outZip)))) {
            File dataDir = workspace.getDataDir();
            if (dataDir.isDirectory()) {
                zipDirectory(dataDir, dataDir, backupDir, zos, count);
            }
            File metaFile = workspace.getProjectMetadataFile();
            if (metaFile != null && metaFile.isFile()) {
                writeZipEntry(metaFile, ENTRY_PROJECT_METADATA, zos, count);
            }
        }
        return new BackupRecord(
                zipName,
                outZip.getAbsolutePath(),
                outZip.lastModified(),
                outZip.length(),
                count[0]
        );
    }

    @NonNull
    public List<BackupRecord> listBackups(@NonNull ProjectWorkspace workspace) {
        File backupDir = workspace.getBackupDir();
        if (!backupDir.isDirectory()) {
            return Collections.emptyList();
        }
        File[] files = backupDir.listFiles((dir, name) -> name.endsWith(".zip"));
        if (files == null) {
            return Collections.emptyList();
        }
        List<BackupRecord> records = new ArrayList<>();
        for (File file : files) {
            int count = countEntries(file);
            records.add(new BackupRecord(
                    file.getName(),
                    file.getAbsolutePath(),
                    file.lastModified(),
                    file.length(),
                    count
            ));
        }
        records.sort(Comparator.comparingLong(BackupRecord::getCreatedAtMs).reversed());
        return records;
    }

    @NonNull
    public RestoreResult restoreBackup(@NonNull ProjectWorkspace workspace, @NonNull String backupFileName)
            throws IOException {
        if (backupFileName.contains("/") || backupFileName.contains("\\") || backupFileName.contains("..")) {
            throw new SecurityException("Invalid backup filename: " + backupFileName);
        }
        File zipFile = new File(workspace.getBackupDir(), backupFileName);
        if (!zipFile.isFile()) {
            return new RestoreResult(false, 0, "Backup archive not found: " + backupFileName);
        }

        File dataDir = workspace.getDataDir();
        if (!dataDir.exists() && !dataDir.mkdirs()) {
            throw new IOException("Cannot prepare project data directory");
        }
        String canonicalDataRoot = dataDir.getCanonicalPath();
        File metaFile = workspace.getProjectMetadataFile();

        int restoredCount = 0;
        byte[] buffer = new byte[8192];

        try (ZipFile zip = new ZipFile(zipFile)) {
            // Pre-validate every entry before touching the workspace (Zip-slip protection).
            Enumeration<? extends ZipEntry> validateEnum = zip.entries();
            while (validateEnum.hasMoreElements()) {
                ZipEntry entry = validateEnum.nextElement();
                String name = entry.getName().replace('\\', '/');
                if (ENTRY_PROJECT_METADATA.equals(name)) {
                    continue;
                }
                if (!name.startsWith(ENTRY_DATA_PREFIX)) {
                    throw new SecurityException("Unexpected archive entry outside data/: " + name);
                }
                String rel = name.substring(ENTRY_DATA_PREFIX.length());
                if (rel.isEmpty() && entry.isDirectory()) {
                    continue;
                }
                File checkTarget = new File(dataDir, rel);
                if (!checkTarget.getCanonicalPath().startsWith(canonicalDataRoot + File.separator)) {
                    throw new SecurityException("Zip-slip entry blocked: " + name);
                }
            }

            Enumeration<? extends ZipEntry> extractEnum = zip.entries();
            while (extractEnum.hasMoreElements()) {
                ZipEntry entry = extractEnum.nextElement();
                String name = entry.getName().replace('\\', '/');
                if (entry.isDirectory()) {
                    continue;
                }
                if (ENTRY_PROJECT_METADATA.equals(name)) {
                    if (metaFile != null) {
                        File parent = metaFile.getParentFile();
                        if (parent != null && !parent.exists()) {
                            parent.mkdirs();
                        }
                        copyStreamToFile(zip, entry, metaFile, buffer);
                        restoredCount++;
                    }
                    continue;
                }
                String rel = name.substring(ENTRY_DATA_PREFIX.length());
                if (rel.isEmpty()) {
                    continue;
                }
                File dest = new File(dataDir, rel);
                File parent = dest.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("Cannot create directory: " + parent.getAbsolutePath());
                }
                copyStreamToFile(zip, entry, dest, buffer);
                restoredCount++;
            }
        }
        return new RestoreResult(true, restoredCount,
                "Restored " + restoredCount + " file(s) from " + backupFileName);
    }

    private static void copyStreamToFile(ZipFile zip, ZipEntry entry, File dest, byte[] buffer)
            throws IOException {
        try (BufferedInputStream in = new BufferedInputStream(zip.getInputStream(entry));
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(dest))) {
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
        }
    }

    private static void zipDirectory(File rootDataDir,
                                     File currentDir,
                                     File skipBackupDir,
                                     ZipOutputStream zos,
                                     int[] count) throws IOException {
        File[] children = currentDir.listFiles();
        if (children == null) {
            return;
        }
        String skipCanonical = skipBackupDir.getCanonicalPath();
        for (File child : children) {
            if (".nomedia".equals(child.getName())) {
                continue;
            }
            if (child.getCanonicalPath().equals(skipCanonical)) {
                continue;
            }
            if (child.isDirectory()) {
                zipDirectory(rootDataDir, child, skipBackupDir, zos, count);
            } else if (child.isFile()) {
                String rel = rootDataDir.toURI().relativize(child.toURI()).getPath();
                writeZipEntry(child, ENTRY_DATA_PREFIX + rel, zos, count);
            }
        }
    }

    private static void writeZipEntry(File file,
                                      String entryName,
                                      ZipOutputStream zos,
                                      int[] count) throws IOException {
        byte[] buffer = new byte[8192];
        ZipEntry entry = new ZipEntry(entryName);
        zos.putNextEntry(entry);
        try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(file))) {
            int len;
            while ((len = in.read(buffer)) != -1) {
                zos.write(buffer, 0, len);
            }
        }
        zos.closeEntry();
        count[0]++;
    }

    private static int countEntries(File zipFile) {
        int count = 0;
        try (ZipFile zip = new ZipFile(zipFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                if (!entries.nextElement().isDirectory()) {
                    count++;
                }
            }
        } catch (IOException ignored) {
        }
        return count;
    }
}
