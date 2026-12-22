package pro.sketchware.ai.project;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import pro.sketchware.ai.context.JavaXmlSymbolInspector;
import pro.sketchware.ai.context.ProjectMemoryStore;
import pro.sketchware.ai.model.BackupRecord;
import pro.sketchware.ai.model.ChangePlan;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.model.ProjectMemory;
import pro.sketchware.ai.security.ProjectPathValidator;

/**
 * Builds diff-backed {@link ChangePlan} proposals, enforces per-file/batch approvals,
 * creates automatic pre-edit ZIP backups, applies file changes with rollback protection,
 * validates XML/Java/JSON outputs, and updates {@link ProjectMemoryStore}.
 */
public final class ChangePlanEngine {

    public static final class ApplyResult {
        public final ChangePlan updatedPlan;
        @Nullable
        public final BackupRecord backupRecord;
        public final List<String> appliedFiles;
        public final List<String> validationWarnings;

        public ApplyResult(@NonNull ChangePlan updatedPlan,
                           @Nullable BackupRecord backupRecord,
                           @NonNull List<String> appliedFiles,
                           @NonNull List<String> validationWarnings) {
            this.updatedPlan = updatedPlan;
            this.backupRecord = backupRecord;
            this.appliedFiles = Collections.unmodifiableList(new ArrayList<>(appliedFiles));
            this.validationWarnings = Collections.unmodifiableList(new ArrayList<>(validationWarnings));
        }

        public boolean hasWarnings() {
            return !validationWarnings.isEmpty();
        }
    }

    private final ProjectContextScanner scanner;
    private final ProjectBackupManager backupManager;

    public ChangePlanEngine() {
        this(new ProjectContextScanner(), new ProjectBackupManager());
    }

    public ChangePlanEngine(@NonNull ProjectContextScanner scanner,
                            @NonNull ProjectBackupManager backupManager) {
        this.scanner = scanner;
        this.backupManager = backupManager;
    }

    @NonNull
    public ChangePlan buildPlanFromSpecs(@NonNull ProjectWorkspace workspace,
                                         @NonNull String title,
                                         @NonNull String summary,
                                         @NonNull List<AiFileEditParser.AiEditSpec> specs) throws IOException {
        if (specs.isEmpty()) {
            throw new IllegalArgumentException("Cannot create an empty change plan");
        }
        Set<String> seenPaths = new HashSet<>();
        List<FileChangeProposal> proposals = new ArrayList<>();

        for (AiFileEditParser.AiEditSpec spec : specs) {
            String path = ProjectPathValidator.requireEditablePath(spec.path);
            if (!seenPaths.add(path)) {
                throw new IllegalArgumentException("Duplicate proposal targeting the same file: " + path);
            }

            File srcFile = ProjectPathValidator.resolveSafeFile(workspace.getDataDir(), path);
            FileChangeProposal.Action effectiveAction = spec.action;
            String originalContent = "";
            String proposedContent = spec.content;
            String targetPath = "";

            if (effectiveAction == FileChangeProposal.Action.CREATE && srcFile.isFile()) {
                effectiveAction = FileChangeProposal.Action.MODIFY;
            } else if (effectiveAction == FileChangeProposal.Action.MODIFY && !srcFile.isFile()) {
                effectiveAction = FileChangeProposal.Action.CREATE;
            }

            if (effectiveAction == FileChangeProposal.Action.MODIFY) {
                originalContent = scanner.readFile(workspace, path);
            } else if (effectiveAction == FileChangeProposal.Action.DELETE) {
                if (!srcFile.isFile()) {
                    throw new IOException("Cannot delete non-existent file: " + path);
                }
                originalContent = scanner.readFile(workspace, path);
                proposedContent = "";
            } else if (effectiveAction == FileChangeProposal.Action.RENAME) {
                if (!srcFile.isFile()) {
                    throw new IOException("Cannot rename non-existent file: " + path);
                }
                targetPath = ProjectPathValidator.requireEditablePath(spec.targetPath);
                if (!seenPaths.add(targetPath)) {
                    throw new IllegalArgumentException("Conflicting target rename path: " + targetPath);
                }
                File dstFile = ProjectPathValidator.resolveSafeFile(workspace.getDataDir(), targetPath);
                if (dstFile.exists()) {
                    throw new IllegalArgumentException("Rename destination already exists: " + targetPath);
                }
                originalContent = scanner.readFile(workspace, path);
                proposedContent = spec.content.isEmpty() ? originalContent : spec.content;
            }

            String diffOldPath = effectiveAction == FileChangeProposal.Action.CREATE ? "/dev/null" : path;
            String diffNewPath = switch (effectiveAction) {
                case DELETE -> "/dev/null";
                case RENAME -> targetPath;
                default -> path;
            };
            UnifiedDiffBuilder.DiffResult diff = UnifiedDiffBuilder.buildDiff(
                    diffOldPath, diffNewPath, originalContent, proposedContent);

            proposals.add(new FileChangeProposal.Builder(effectiveAction, path)
                    .targetRelativePath(targetPath)
                    .reason(spec.reason)
                    .originalContent(originalContent)
                    .proposedContent(proposedContent)
                    .unifiedDiff(diff.unifiedDiff)
                    .addedLines(diff.addedLines)
                    .removedLines(diff.removedLines)
                    .approvalState(FileChangeProposal.ApprovalState.PENDING)
                    .build());
        }

        return new ChangePlan.Builder(workspace.getProjectId())
                .title(title)
                .summary(summary)
                .proposals(proposals)
                .build();
    }

    @NonNull
    public ChangePlan setProposalApproval(@NonNull ChangePlan plan,
                                          @NonNull String proposalId,
                                          @NonNull FileChangeProposal.ApprovalState state) {
        if (plan.isApplied()) {
            return plan;
        }
        List<FileChangeProposal> updated = new ArrayList<>();
        for (FileChangeProposal p : plan.getProposals()) {
            if (p.getId().equals(proposalId)) {
                updated.add(p.toBuilder().approvalState(state).build());
            } else {
                updated.add(p);
            }
        }
        return plan.toBuilder().proposals(updated).build();
    }

    @NonNull
    public ChangePlan setAllApproval(@NonNull ChangePlan plan,
                                     @NonNull FileChangeProposal.ApprovalState state) {
        if (plan.isApplied()) {
            return plan;
        }
        List<FileChangeProposal> updated = new ArrayList<>();
        for (FileChangeProposal p : plan.getProposals()) {
            updated.add(p.toBuilder().approvalState(state).build());
        }
        return plan.toBuilder().proposals(updated).build();
    }

    @NonNull
    public ApplyResult applyApprovedPlan(@NonNull ProjectWorkspace workspace,
                                         @NonNull ChangePlan plan,
                                         boolean createBackup,
                                         @Nullable ProjectMemoryStore memoryStore) throws IOException {
        if (plan.isApplied()) {
            throw new IllegalStateException("This change plan has already been applied");
        }
        List<FileChangeProposal> approved = new ArrayList<>();
        for (FileChangeProposal proposal : plan.getProposals()) {
            if (proposal.getApprovalState() == FileChangeProposal.ApprovalState.APPROVED) {
                approved.add(proposal);
            }
        }
        if (approved.isEmpty()) {
            throw new IllegalStateException("Approve at least one file change before applying");
        }

        BackupRecord backupRecord = null;
        if (createBackup) {
            backupRecord = backupManager.createBackup(workspace, "plan");
        }

        Map<File, byte[]> rollbackSnapshots = new LinkedHashMap<>();
        List<File> createdToRemoveOnRollback = new ArrayList<>();
        List<String> appliedNames = new ArrayList<>();

        try {
            for (FileChangeProposal proposal : approved) {
                String path = ProjectPathValidator.requireEditablePath(proposal.getRelativePath());
                File srcFile = ProjectPathValidator.resolveSafeFile(workspace.getDataDir(), path);

                switch (proposal.getAction()) {
                    case CREATE, MODIFY -> {
                        snapshotForRollback(srcFile, rollbackSnapshots, createdToRemoveOnRollback);
                        writeUtf8(srcFile, proposal.getProposedContent());
                        appliedNames.add(path);
                    }
                    case DELETE -> {
                        snapshotForRollback(srcFile, rollbackSnapshots, createdToRemoveOnRollback);
                        if (srcFile.exists() && !srcFile.delete()) {
                            throw new IOException("Failed to delete file: " + path);
                        }
                        appliedNames.add(path + " (deleted)");
                    }
                    case RENAME -> {
                        String targetPath = ProjectPathValidator.requireEditablePath(proposal.getTargetRelativePath());
                        File dstFile = ProjectPathValidator.resolveSafeFile(workspace.getDataDir(), targetPath);
                        if (dstFile.exists()) {
                            throw new IOException("Rename destination already exists: " + targetPath);
                        }
                        snapshotForRollback(srcFile, rollbackSnapshots, createdToRemoveOnRollback);
                        snapshotForRollback(dstFile, rollbackSnapshots, createdToRemoveOnRollback);
                        String content = !proposal.getProposedContent().isEmpty()
                                ? proposal.getProposedContent()
                                : proposal.getOriginalContent();
                        writeUtf8(dstFile, content);
                        if (srcFile.exists() && !srcFile.delete()) {
                            throw new IOException("Failed to remove original file during rename: " + path);
                        }
                        appliedNames.add(path + " -> " + targetPath);
                    }
                }
            }
        } catch (IOException | RuntimeException failure) {
            rollback(rollbackSnapshots, createdToRemoveOnRollback);
            if (failure instanceof IOException io) {
                throw io;
            }
            throw new IOException("Failed while applying changes: " + failure.getMessage(), failure);
        }

        List<String> validationWarnings = JavaXmlSymbolInspector.validateAppliedProposals(approved);
        List<String> report = new ArrayList<>();
        if (validationWarnings.isEmpty()) {
            report.add("Validated " + appliedNames.size() + " modified file(s): no XML/Java/JSON syntax issues.");
        } else {
            report.addAll(validationWarnings);
        }

        ChangePlan finalized = plan.toBuilder()
                .applied(true)
                .backupPath(backupRecord != null ? backupRecord.getAbsolutePath() : "")
                .validationReport(report)
                .build();

        if (memoryStore != null && !workspace.getProjectId().isEmpty()) {
            String backupName = backupRecord != null ? backupRecord.getFileName() : "";
            String recSummary = !plan.getSummary().isEmpty() ? plan.getSummary() : plan.getTitle();
            memoryStore.recordApprovedModification(
                    workspace.getProjectId(),
                    new ProjectMemory.ApprovedModificationRecord(
                            System.currentTimeMillis(),
                            recSummary,
                            appliedNames,
                            backupName
                    )
            );
        }

        return new ApplyResult(finalized, backupRecord, appliedNames, validationWarnings);
    }

    private static void snapshotForRollback(File file,
                                            Map<File, byte[]> existingSnapshots,
                                            List<File> createdToRemove) throws IOException {
        if (existingSnapshots.containsKey(file) || createdToRemove.contains(file)) {
            return;
        }
        if (file.isFile()) {
            existingSnapshots.put(file, Files.readAllBytes(file.toPath()));
        } else {
            createdToRemove.add(file);
        }
    }

    private static void rollback(Map<File, byte[]> existingSnapshots, List<File> createdToRemove) {
        for (File created : createdToRemove) {
            if (created.exists()) {
                created.delete();
            }
        }
        for (Map.Entry<File, byte[]> entry : existingSnapshots.entrySet()) {
            try {
                File parent = entry.getKey().getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                Files.write(entry.getKey().toPath(), entry.getValue());
            } catch (IOException ignored) {
            }
        }
    }

    private static void writeUtf8(File target, String content) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Unable to create parent directory: " + parent.getAbsolutePath());
        }
        Files.writeString(target.toPath(), content, StandardCharsets.UTF_8);
    }
}
