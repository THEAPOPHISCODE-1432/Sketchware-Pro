package pro.sketchware.ai.project;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import pro.sketchware.ai.context.ProjectMemoryStore;
import pro.sketchware.ai.model.BackupRecord;
import pro.sketchware.ai.model.ChangePlan;
import pro.sketchware.ai.model.CodeSearchMatch;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.model.ProjectContextSnapshot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ChangePlanAndBackupTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private ProjectWorkspace createSampleWorkspace() throws Exception {
        File dataDir = tempFolder.newFolder("data_605");
        File backupDir = tempFolder.newFolder("backups_605");
        File metaFile = tempFolder.newFile("project");
        Files.writeString(metaFile.toPath(), "metadata", StandardCharsets.UTF_8);

        File javaDir = new File(dataDir, "files/java");
        File layoutDir = new File(dataDir, "files/resource/layout");
        File valuesDir = new File(dataDir, "files/resource/values");
        assertTrue(javaDir.mkdirs());
        assertTrue(layoutDir.mkdirs());
        assertTrue(valuesDir.mkdirs());

        Files.writeString(new File(javaDir, "MainActivity.java").toPath(),
                "package com.demo;\npublic class MainActivity {\n    public void greet() {}\n}\n",
                StandardCharsets.UTF_8);
        Files.writeString(new File(javaDir, "Obsolete.java").toPath(),
                "package com.demo;\npublic class Obsolete {}\n",
                StandardCharsets.UTF_8);
        Files.writeString(new File(layoutDir, "main.xml").toPath(),
                "<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\">\n"
                        + "    <TextView android:id=\"@+id/hello\"/>\n"
                        + "</LinearLayout>\n",
                StandardCharsets.UTF_8);
        // Sensitive file that must be excluded from scans and never readable
        Files.writeString(new File(valuesDir, "secrets.xml").toPath(),
                "<resources><string name=\"api_secret\">TOP_SECRET</string></resources>",
                StandardCharsets.UTF_8);
        // Protected binary internal bean file that must stay excluded
        Files.writeString(new File(dataDir, "file").toPath(), "encrypted-bean", StandardCharsets.UTF_8);

        return ProjectWorkspace.forDirectory("605", dataDir, metaFile, backupDir);
    }

    @Test
    public void scanner_excludesSecretsSearchesCodeAndExtractsSymbols() throws Exception {
        ProjectWorkspace ws = createSampleWorkspace();
        ProjectContextScanner scanner = new ProjectContextScanner();

        ProjectContextSnapshot snapshot = scanner.scanWorkspace(ws, null);
        assertEquals(3, snapshot.getFiles().size());
        assertEquals(List.of("files/resource/values/secrets.xml"), snapshot.getExcludedSensitivePaths());

        List<CodeSearchMatch> matches = scanner.searchSourceCode(ws, "greet", false, 10);
        assertEquals(1, matches.size());
        assertEquals("files/java/MainActivity.java", matches.get(0).getRelativePath());
        assertEquals(3, matches.get(0).getLineNumber());

        // Search must NEVER match contents inside excluded secrets.xml
        assertTrue(scanner.searchSourceCode(ws, "TOP_SECRET", false, 10).isEmpty());
    }

    @Test
    public void aiEditParser_parsesStructuredJsonPlanAndPlainProse() {
        String fenced = ""
                + "Here is the update plan:\n"
                + "```json\n"
                + "{\n"
                + "  \"summary\": \"Add helper and update layout\",\n"
                + "  \"changes\": [\n"
                + "    {\"action\":\"create\",\"path\":\"files/java/Helper.java\",\"reason\":\"New helper\",\"content\":\"package com.demo; class Helper {}\"},\n"
                + "    {\"action\":\"modify\",\"path\":\"files/resource/layout/main.xml\",\"reason\":\"Fix UI\",\"content\":\"<LinearLayout/>\"}\n"
                + "  ]\n"
                + "}\n"
                + "```\n";

        AiFileEditParser.ParsedEditResponse parsed = AiFileEditParser.parseResponse(fenced);
        assertNull(parsed.parseError);
        assertEquals("Add helper and update layout", parsed.summary);
        assertEquals(2, parsed.edits.size());
        assertEquals(FileChangeProposal.Action.CREATE, parsed.edits.get(0).action);
        assertEquals(FileChangeProposal.Action.MODIFY, parsed.edits.get(1).action);

        AiFileEditParser.ParsedEditResponse proseOnly =
                AiFileEditParser.parseResponse("Just an explanation about MainActivity.");
        assertFalse(proseOnly.hasEdits());
        assertNull(proseOnly.parseError);
    }

    @Test
    public void changePlanEngine_requiresApprovalBackupsBeforeApplyValidatesAndSupportsRestore() throws Exception {
        ProjectWorkspace ws = createSampleWorkspace();
        ProjectContextScanner scanner = new ProjectContextScanner();
        ProjectBackupManager backupMgr = new ProjectBackupManager();
        ChangePlanEngine engine = new ChangePlanEngine(scanner, backupMgr);
        ProjectMemoryStore memoryStore = new ProjectMemoryStore(
                new ProjectMemoryStore.FileMemoryStorage(tempFolder.newFolder("mem"))
        );

        List<AiFileEditParser.AiEditSpec> specs = List.of(
                new AiFileEditParser.AiEditSpec(
                        FileChangeProposal.Action.MODIFY,
                        "files/java/MainActivity.java",
                        "",
                        "Update greet method",
                        "package com.demo;\npublic class MainActivity {\n    public void greet() { System.out.println(1); }\n}\n"
                ),
                new AiFileEditParser.AiEditSpec(
                        FileChangeProposal.Action.CREATE,
                        "files/java/NewRepo.java",
                        "",
                        "Add repository class",
                        "package com.demo;\npublic class NewRepo {}\n"
                ),
                new AiFileEditParser.AiEditSpec(
                        FileChangeProposal.Action.RENAME,
                        "files/java/Obsolete.java",
                        "files/java/RenamedOld.java",
                        "Rename old class",
                        "package com.demo;\npublic class RenamedOld {}\n"
                )
        );

        ChangePlan pendingPlan = engine.buildPlanFromSpecs(ws, "Refactor demo", "Three file updates", specs);
        assertEquals(3, pendingPlan.countByState(FileChangeProposal.ApprovalState.PENDING));

        // Approve MODIFY and RENAME, reject CREATE to test per-file selective approval
        ChangePlan partialPlan = engine.setProposalApproval(
                pendingPlan, pendingPlan.getProposals().get(0).getId(), FileChangeProposal.ApprovalState.APPROVED);
        partialPlan = engine.setProposalApproval(
                partialPlan, partialPlan.getProposals().get(1).getId(), FileChangeProposal.ApprovalState.REJECTED);
        partialPlan = engine.setProposalApproval(
                partialPlan, partialPlan.getProposals().get(2).getId(), FileChangeProposal.ApprovalState.APPROVED);

        ChangePlanEngine.ApplyResult res = engine.applyApprovedPlan(ws, partialPlan, true, memoryStore);
        assertTrue(res.updatedPlan.isApplied());
        assertNotNull(res.backupRecord);
        assertFalse(res.hasWarnings());
        assertEquals(2, res.appliedFiles.size());

        // Verify disk state matches ONLY approved items
        assertTrue(scanner.readFile(ws, "files/java/MainActivity.java").contains("System.out.println(1)"));
        assertFalse(new File(ws.getDataDir(), "files/java/NewRepo.java").exists());
        assertFalse(new File(ws.getDataDir(), "files/java/Obsolete.java").exists());
        assertTrue(new File(ws.getDataDir(), "files/java/RenamedOld.java").isFile());

        // Verify ProjectMemory recorded the approved edit
        assertEquals(1, memoryStore.getMemory("605").getApprovedModifications().size());

        // Restore pre-edit ZIP backup and confirm MainActivity reverted to original pre-edit content
        List<BackupRecord> backups = backupMgr.listBackups(ws);
        assertEquals(1, backups.size());
        ProjectBackupManager.RestoreResult restore = backupMgr.restoreBackup(ws, backups.get(0).getFileName());
        assertTrue(restore.success);
        assertFalse(scanner.readFile(ws, "files/java/MainActivity.java").contains("System.out.println(1)"));
        assertTrue(new File(ws.getDataDir(), "files/java/Obsolete.java").isFile());
    }

    @Test(expected = SecurityException.class)
    public void backupManager_blocksZipSlipOnRestore() throws Exception {
        ProjectWorkspace ws = createSampleWorkspace();
        File evilZip = new File(ws.getBackupDir(), "evil_slip.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(evilZip))) {
            zos.putNextEntry(new ZipEntry("data/../../outside.txt"));
            zos.write("pwn".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        new ProjectBackupManager().restoreBackup(ws, "evil_slip.zip");
    }
}
