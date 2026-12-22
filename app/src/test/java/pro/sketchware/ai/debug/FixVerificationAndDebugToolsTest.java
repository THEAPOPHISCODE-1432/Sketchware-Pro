package pro.sketchware.ai.debug;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import pro.sketchware.ai.mcp.McpConnectionManager;
import pro.sketchware.ai.model.BuildRecord;
import pro.sketchware.ai.model.BuildStatus;
import pro.sketchware.ai.model.BuildType;
import pro.sketchware.ai.model.DiagnosticReport;
import pro.sketchware.ai.model.FixVerificationState;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;
import pro.sketchware.ai.tools.AgentToolExecutor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class FixVerificationAndDebugToolsTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void fixVerificationEngine_tracksStaticAndBuildOutcomesHonestly() throws Exception {
        File dataDir = tempFolder.newFolder("data_810");
        File backupDir = tempFolder.newFolder("bak_810");
        File javaDir = new File(dataDir, "files/java");
        File layoutDir = new File(dataDir, "files/resource/layout");
        assertTrue(javaDir.mkdirs());
        assertTrue(layoutDir.mkdirs());

        File mainJava = new File(javaDir, "MainActivity.java");
        Files.writeString(mainJava.toPath(),
                "package com.example.verify;\npublic class MainActivity { void broken() { \n",
                StandardCharsets.UTF_8);
        Files.writeString(new File(layoutDir, "main.xml").toPath(),
                "<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"/>",
                StandardCharsets.UTF_8);

        ProjectWorkspace ws = ProjectWorkspace.forDirectory("810", dataDir, null, backupDir);
        ProjectContextScanner.MetadataAdapter meta = id -> new ProjectContextScanner.MetadataInfo(
                "Verify", "Verify", "com.example.verify", "1.0", "1", "24", "34",
                true, true, List.of("MainActivity"), List.of("main.xml"), false
        );

        FixVerificationEngine verifier = new FixVerificationEngine();

        // Broken brace -> static verification MUST fail
        FixVerificationState.Result brokenRes = verifier.verifyStaticChecks(ws, meta);
        assertEquals(FixVerificationState.VALIDATION_FAILED, brokenRes.getState());
        assertFalse(brokenRes.getState().isPassing());

        // Fix syntax -> static check passes (still distinct from full APK build!)
        Files.writeString(mainJava.toPath(),
                "package com.example.verify;\npublic class MainActivity { void ok() {} }\n",
                StandardCharsets.UTF_8);
        FixVerificationState.Result staticOk = verifier.verifyStaticChecks(ws, meta);
        assertEquals(FixVerificationState.STATIC_VALIDATED, staticOk.getState());
        assertTrue(staticOk.getState().isPassing());

        // Failed rebuild -> BUILD_STILL_FAILING with parsed diagnostics
        BuildRecord failedBuild = new BuildRecord.Builder("810")
                .buildType(BuildType.DEBUG_APK)
                .status(BuildStatus.FAILED)
                .summaryMessage("Java compilation failed")
                .logSnippet("1. ERROR in /.../MainActivity.java (at line 2)\nIntent i;\nIntent cannot be resolved to a type")
                .build();
        FixVerificationState.Result failOutcome = verifier.evaluateBuildOutcome(failedBuild, ws, meta);
        assertEquals(FixVerificationState.BUILD_STILL_FAILING, failOutcome.getState());
        assertNotNull(failOutcome.getLatestDiagnostics());
        assertTrue(failOutcome.getLatestDiagnostics().hasFindings());

        // Cancelled rebuild -> remains APPLIED_UNVERIFIED
        BuildRecord cancelledBuild = new BuildRecord.Builder("810")
                .buildType(BuildType.DEBUG_APK)
                .status(BuildStatus.CANCELLED)
                .summaryMessage("Build cancelled")
                .build();
        FixVerificationState.Result cancelledOutcome = verifier.evaluateBuildOutcome(cancelledBuild, ws, meta);
        assertEquals(FixVerificationState.APPLIED_UNVERIFIED, cancelledOutcome.getState());

        // Successful rebuild -> BUILD_VERIFIED
        BuildRecord okBuild = new BuildRecord.Builder("810")
                .buildType(BuildType.DEBUG_APK)
                .status(BuildStatus.SUCCESS)
                .outputPath("/sdcard/.sketchware/mysc/810/bin/app.apk")
                .summaryMessage("Debug APK built (1024 KB)")
                .build();
        FixVerificationState.Result verifiedOutcome = verifier.evaluateBuildOutcome(okBuild, ws, meta);
        assertEquals(FixVerificationState.BUILD_VERIFIED, verifiedOutcome.getState());
        assertTrue(verifiedOutcome.getState().isPassing());
    }

    @Test
    public void debugFixPromptBuilder_andAgentDiagnosticToolsWorkWithoutLeakingSecrets() throws Exception {
        File dataDir = tempFolder.newFolder("data_811");
        File backupDir = tempFolder.newFolder("bak_811");
        File javaDir = new File(dataDir, "files/java");
        File valuesDir = new File(dataDir, "files/resource/values");
        assertTrue(javaDir.mkdirs());
        assertTrue(valuesDir.mkdirs());

        Files.writeString(new File(javaDir, "MainActivity.java").toPath(),
                "package com.example.tools;\npublic class MainActivity { Toast t; }\n",
                StandardCharsets.UTF_8);
        Files.writeString(new File(valuesDir, "secrets.xml").toPath(),
                "<resources><string name=\"api_key\">DO_NOT_LEAK_99</string></resources>",
                StandardCharsets.UTF_8);

        ProjectWorkspace ws = ProjectWorkspace.forDirectory("811", dataDir, null, backupDir);
        ProjectContextScanner.MetadataAdapter meta = id -> new ProjectContextScanner.MetadataInfo(
                "Tools", "Tools", "com.example.tools", "1.0", "1", "26", "34",
                true, true, List.of("MainActivity"), List.of(), false
        );

        String ecjLog = "1. ERROR in /.../MainActivity.java (at line 2)\nToast cannot be resolved to a type\n";
        ProjectContextScanner scanner = new ProjectContextScanner();
        DiagnosticReport report = new LogDiagnosticAnalyzer(scanner, new pro.sketchware.ai.build.PreBuildValidator(scanner))
                .analyze("Last Compile Log", ecjLog, ws, meta);
        ProjectContextSnapshot snap = scanner.scanWorkspace(ws, meta);

        String prompt = DebugFixPromptBuilder.buildPrompt(
                report, ecjLog, ws, scanner, snap, "Fix missing Toast import");
        assertTrue(prompt.contains("Toast cannot be resolved to a type"));
        assertTrue(prompt.contains("Referenced Project File (files/java/MainActivity.java)"));
        assertFalse(prompt.contains("DO_NOT_LEAK_99"));

        AgentToolExecutor executor = new AgentToolExecutor(
                scanner,
                McpConnectionManager.createIsolatedForTest(),
                new pro.sketchware.ai.build.PreBuildValidator(scanner),
                new LogDiagnosticAnalyzer(scanner, new pro.sketchware.ai.build.PreBuildValidator(scanner)),
                scId -> ecjLog
        );

        String validateJson = executor.executeTool("validate_project", "{}", ws, meta, false);
        assertTrue(validateJson.contains("\"passed\":true"));

        String diagJson = executor.executeTool("inspect_compile_diagnostics", "{}", ws, meta, false);
        assertTrue(diagJson.contains("MISSING_IMPORT"));
        assertTrue(diagJson.contains("quickFixCount\":1"));
        assertTrue(diagJson.contains("files/java/MainActivity.java"));
        assertFalse(diagJson.contains("DO_NOT_LEAK_99"));
    }
}
