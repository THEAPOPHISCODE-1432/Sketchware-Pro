package pro.sketchware.ai.debug;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import pro.sketchware.ai.model.ChangePlan;
import pro.sketchware.ai.model.DiagnosticCategory;
import pro.sketchware.ai.model.DiagnosticFinding;
import pro.sketchware.ai.model.DiagnosticReport;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.project.ChangePlanEngine;
import pro.sketchware.ai.project.ProjectBackupManager;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class LogDiagnosticAnalyzerAndImportFixTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void analyzesEcjMissingImportAaptResourceAndBuildsQuickImportFix() throws Exception {
        File dataDir = tempFolder.newFolder("data_801");
        File backupDir = tempFolder.newFolder("bak_801");
        File javaDir = new File(dataDir, "files/java");
        File layoutDir = new File(dataDir, "files/resource/layout");
        assertTrue(javaDir.mkdirs());
        assertTrue(layoutDir.mkdirs());

        Files.writeString(new File(javaDir, "MainActivity.java").toPath(),
                "package com.example.shop;\n\nimport android.os.Bundle;\n\n"
                        + "public class MainActivity {\n"
                        + "    RecyclerView list;\n"
                        + "    MainAdapter adapter;\n"
                        + "}\n",
                StandardCharsets.UTF_8);
        Files.writeString(new File(javaDir, "MainAdapter.java").toPath(),
                "package com.example.shop.adapter;\npublic class MainAdapter {}\n",
                StandardCharsets.UTF_8);
        Files.writeString(new File(layoutDir, "main.xml").toPath(),
                "<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"/>",
                StandardCharsets.UTF_8);

        ProjectWorkspace ws = ProjectWorkspace.forDirectory("801", dataDir, null, backupDir);
        ProjectContextScanner.MetadataAdapter meta = id -> new ProjectContextScanner.MetadataInfo(
                "Shop", "Shop", "com.example.shop", "1.0", "1", "26", "34",
                true, true, List.of("MainActivity"), List.of("main.xml"), false
        );

        String ecjAndAaptLog = ""
                + "1. ERROR in /storage/emulated/0/.sketchware/mysc/801/app/src/main/java/com/example/shop/MainActivity.java (at line 6)\n"
                + "\tRecyclerView list;\n"
                + "\t^^^^^^^^^^^^\n"
                + "RecyclerView cannot be resolved to a type\n"
                + "----------\n"
                + "2. ERROR in /storage/emulated/0/.sketchware/mysc/801/app/src/main/java/com/example/shop/MainActivity.java (at line 7)\n"
                + "\tMainAdapter adapter;\n"
                + "\t^^^^^^^^^^^\n"
                + "MainAdapter cannot be resolved to a type\n"
                + "----------\n"
                + "ERROR:/storage/emulated/0/.sketchware/mysc/801/app/src/main/res/layout/main.xml:4: AAPT: error: resource string/missing_title (aka com.example.shop:string/missing_title) not found.\n";

        LogDiagnosticAnalyzer analyzer = new LogDiagnosticAnalyzer();
        DiagnosticReport report = analyzer.analyze("Last Compile Log", ecjAndAaptLog, ws, meta);

        assertTrue(report.hasErrors());
        assertEquals(2, report.countCategory(DiagnosticCategory.MISSING_IMPORT));
        assertEquals(1, report.countCategory(DiagnosticCategory.MISSING_RESOURCE));
        assertTrue(report.getReferencedFiles().contains("files/java/MainActivity.java"));
        assertEquals(1, report.getQuickFixSpecs().size());

        ChangePlanEngine engine = new ChangePlanEngine(new ProjectContextScanner(), new ProjectBackupManager());
        ChangePlan plan = engine.buildPlanFromSpecs(ws, "Fix imports", "Add imports", report.getQuickFixSpecs());
        plan = engine.setAllApproval(plan, FileChangeProposal.ApprovalState.APPROVED);
        ChangePlanEngine.ApplyResult applied = engine.applyApprovedPlanWithBackup(ws, plan, true, null);

        assertEquals(1, applied.appliedFiles.size());
        assertNotNull(applied.backupRecord);
        String updatedJava = Files.readString(new File(javaDir, "MainActivity.java").toPath(), StandardCharsets.UTF_8);
        assertTrue(updatedJava.contains("import androidx.recyclerview.widget.RecyclerView;"));
        assertTrue(updatedJava.contains("import com.example.shop.adapter.MainAdapter;"));
    }

    @Test
    public void detectsDependencyConflictsManifestMismatchesAndAndroidRShadow() throws Exception {
        File dataDir = tempFolder.newFolder("data_802");
        File backupDir = tempFolder.newFolder("bak_802");
        File javaDir = new File(dataDir, "files/java");
        File layoutDir = new File(dataDir, "files/resource/layout");
        assertTrue(javaDir.mkdirs());
        assertTrue(layoutDir.mkdirs());

        Files.writeString(new File(javaDir, "MainActivity.java").toPath(),
                "package com.example.app;\n"
                        + "import android.R;\n"
                        + "import android.content.Intent;\n"
                        + "import android.Manifest;\n"
                        + "public class MainActivity {\n"
                        + "    void go() {\n"
                        + "        Intent i = new Intent(this, CheckoutActivity.class);\n"
                        + "        String p = Manifest.permission.CAMERA;\n"
                        + "    }\n"
                        + "}\n",
                StandardCharsets.UTF_8);
        Files.writeString(new File(dataDir, "permission").toPath(),
                "[\"android.permission.INTERNET\"]", StandardCharsets.UTF_8);

        ProjectWorkspace ws = ProjectWorkspace.forDirectory("802", dataDir, null, backupDir);
        ProjectContextScanner.MetadataAdapter meta = id -> new ProjectContextScanner.MetadataInfo(
                "App", "App", "com.example.app", "1.0", "1", "21", "34",
                false, false, List.of("MainActivity"), List.of(), false
        );

        String combinedLog = ""
                + "Duplicate class com.google.common.util.concurrent.ListenableFuture found in modules guava.jar and listenablefuture.jar\n"
                + "Manifest merger failed : uses-sdk:minSdkVersion 21 cannot be smaller than version 24 declared in library\n"
                + "/storage/emulated/0/.sketchware/mysc/802/app/src/main/java/com/example/app/MainActivity.java:10: error: ';' expected\n";

        DiagnosticReport report = new LogDiagnosticAnalyzer().analyze("Compile Log", combinedLog, ws, meta);

        assertEquals(2, report.countCategory(DiagnosticCategory.DEPENDENCY_CONFLICT));
        assertTrue(report.countCategory(DiagnosticCategory.MANIFEST_CONFIG) >= 2);
        assertTrue(report.countCategory(DiagnosticCategory.MISSING_RESOURCE) >= 1);
        assertTrue(report.countCategory(DiagnosticCategory.SYNTAX_ERROR) >= 1);
        String summary = report.formatHumanSummary();
        assertTrue(summary.contains("CheckoutActivity"));
        assertTrue(summary.contains("android.permission.CAMERA"));
        assertTrue(summary.contains("android.R"));
    }

    @Test
    public void runtimeCrashExplainer_resolvesProjectFramesAndExplainsCrashes() throws Exception {
        File dataDir = tempFolder.newFolder("data_803");
        File backupDir = tempFolder.newFolder("bak_803");
        File javaDir = new File(dataDir, "files/java");
        assertTrue(javaDir.mkdirs());

        Files.writeString(new File(javaDir, "DetailActivity.java").toPath(),
                "package com.example.news;\npublic class DetailActivity {}\n", StandardCharsets.UTF_8);

        ProjectWorkspace ws = ProjectWorkspace.forDirectory("803", dataDir, null, backupDir);
        ProjectContextScanner.MetadataAdapter meta = id -> new ProjectContextScanner.MetadataInfo(
                "News", "News", "com.example.news", "1.0", "1", "24", "34",
                true, true, List.of("MainActivity", "DetailActivity"), List.of(), false
        );

        String crashLog = ""
                + "FATAL EXCEPTION: main\n"
                + "Process: com.example.news, PID: 4120\n"
                + "java.lang.NullPointerException: Attempt to invoke virtual method 'void android.widget.TextView.setText(java.lang.CharSequence)' on a null object reference\n"
                + "\tat com.example.news.DetailActivity.onCreate(DetailActivity.java:47)\n"
                + "\tat android.app.Activity.performCreate(Activity.java:8500)\n"
                + "Caused by: android.content.ActivityNotFoundException: Unable to find explicit activity class {com.example.news/com.example.news.PayActivity}\n"
                + "android.os.NetworkOnMainThreadException\n"
                + "\tat com.example.news.DetailActivity.fetch(DetailActivity.java:62)\n";

        DiagnosticReport report = new LogDiagnosticAnalyzer().analyze("Logcat Crash", crashLog, ws, meta);
        assertEquals(2, report.countCategory(DiagnosticCategory.RUNTIME_CRASH));
        assertEquals(1, report.countCategory(DiagnosticCategory.MANIFEST_CONFIG));

        boolean foundNpeWithLine = false;
        boolean foundMissingAct = false;
        for (DiagnosticFinding f : report.getFindings()) {
            if (f.getCategory() == DiagnosticCategory.RUNTIME_CRASH
                    && "files/java/DetailActivity.java".equals(f.getFilePath())
                    && f.getLineNumber() == 47) {
                foundNpeWithLine = true;
                assertFalse(f.getExplanation().isEmpty());
                assertFalse(f.getSuggestedFix().isEmpty());
            }
            if (f.getCategory() == DiagnosticCategory.MANIFEST_CONFIG
                    && f.getSuggestedFix().contains("PayActivity")) {
                foundMissingAct = true;
            }
        }
        assertTrue(foundNpeWithLine);
        assertTrue(foundMissingAct);
    }
}
