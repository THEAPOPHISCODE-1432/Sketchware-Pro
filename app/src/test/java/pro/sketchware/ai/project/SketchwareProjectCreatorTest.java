package pro.sketchware.ai.project;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import pro.sketchware.ai.generator.AppGenerationParser;
import pro.sketchware.ai.model.ChangePlan;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.model.ProjectContextSnapshot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SketchwareProjectCreatorTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void validateSpec_acceptsValidAndRejectsInvalidPackageOrSdk() {
        SketchwareProjectCreator.NewProjectSpec valid =
                new SketchwareProjectCreator.NewProjectSpec.Builder()
                        .appName("Demo App")
                        .packageName("com.example.demo")
                        .minSdk(26)
                        .targetSdk(34)
                        .build();
        SketchwareProjectCreator.validateSpec(valid);

        boolean invalidPkgFailed = false;
        try {
            SketchwareProjectCreator.validateSpec(
                    new SketchwareProjectCreator.NewProjectSpec.Builder()
                            .appName("Bad")
                            .packageName("notavalidpackage")
                            .build());
        } catch (IllegalArgumentException e) {
            invalidPkgFailed = true;
        }
        assertTrue(invalidPkgFailed);

        boolean sdkMismatchFailed = false;
        try {
            SketchwareProjectCreator.validateSpec(
                    new SketchwareProjectCreator.NewProjectSpec.Builder()
                            .appName("BadSdk")
                            .packageName("com.example.bad")
                            .minSdk(34)
                            .targetSdk(28)
                            .build());
        } catch (IllegalArgumentException e) {
            sdkMismatchFailed = true;
        }
        assertTrue(sdkMismatchFailed);
    }

    @Test
    public void createProjectAndApplyAppBlueprint_buildsValidCompilableStructure() throws Exception {
        File dataRoot = tempFolder.newFolder("sketch_data_701");
        File backupRoot = tempFolder.newFolder("sketch_backup_701");
        File metaFile = tempFolder.newFile("project");

        SketchwareProjectCreator creator = new SketchwareProjectCreator(new SketchwareProjectCreator.Backend() {
            @Override
            public String allocateNextProjectId() {
                return "701";
            }

            @Override
            public String allocateNextWorkspaceName() {
                return "ShopApp";
            }

            @Override
            public ProjectWorkspace initializeProject(String scId, SketchwareProjectCreator.NewProjectSpec spec)
                    throws java.io.IOException {
                SketchwareProjectCreator.seedBaseDirectoriesAndResources(dataRoot, spec);
                return ProjectWorkspace.forDirectory(scId, dataRoot, metaFile, backupRoot);
            }
        });

        SketchwareProjectCreator.NewProjectSpec spec =
                new SketchwareProjectCreator.NewProjectSpec.Builder()
                        .appName("Shop & Pay")
                        .packageName("com.demo.shoppay")
                        .colors(0xFF4F46E5, 0xFF3730A3, 0xFF06B6D4)
                        .build();

        ProjectWorkspace ws = creator.createNewProject(spec);
        assertEquals("701", ws.getProjectId());

        String stringsXml = Files.readString(
                new File(dataRoot, "files/resource/values/strings.xml").toPath(), StandardCharsets.UTF_8);
        assertTrue(stringsXml.contains("Shop &amp; Pay"));
        String colorsXml = Files.readString(
                new File(dataRoot, "files/resource/values/colors.xml").toPath(), StandardCharsets.UTF_8);
        assertTrue(colorsXml.contains("#4F46E5"));

        String aiResponse = ""
                + "```json\n"
                + "{\n"
                + "  \"summary\": \"Complete store app with cart\",\n"
                + "  \"appName\": \"Shop & Pay\",\n"
                + "  \"packageName\": \"com.demo.shoppay\",\n"
                + "  \"permissions\": [\"android.permission.INTERNET\"],\n"
                + "  \"activities\": [\"com.demo.shoppay.MainActivity\", \"com.demo.shoppay.CartActivity\"],\n"
                + "  \"changes\": [\n"
                + "    {\"action\":\"create\",\"path\":\"files/java/MainActivity.java\",\"reason\":\"Home\",\"content\":\"package com.demo.shoppay; public class MainActivity {}\"},\n"
                + "    {\"action\":\"create\",\"path\":\"files/java/CartActivity.java\",\"reason\":\"Cart\",\"content\":\"package com.demo.shoppay; public class CartActivity {}\"},\n"
                + "    {\"action\":\"create\",\"path\":\"files/resource/layout/main.xml\",\"reason\":\"Home UI\",\"content\":\"<LinearLayout xmlns:android=\\\"http://schemas.android.com/apk/res/android\\\"><TextView android:id=\\\"@+id/title\\\"/></LinearLayout>\"},\n"
                + "    {\"action\":\"create\",\"path\":\"files/resource/layout/cart.xml\",\"reason\":\"Cart UI\",\"content\":\"<LinearLayout xmlns:android=\\\"http://schemas.android.com/apk/res/android\\\"/>\"}\n"
                + "  ]\n"
                + "}\n"
                + "```\n";

        AppGenerationParser.ParsedAppBlueprint blueprint = AppGenerationParser.parseAppResponse(
                aiResponse, List.of(), List.of());
        assertTrue(blueprint.hasGeneratedFiles());

        ChangePlanEngine engine = new ChangePlanEngine();
        ChangePlan plan = engine.buildPlanFromSpecs(ws, "Store App", blueprint.summary, blueprint.fileSpecs);
        plan = engine.setAllApproval(plan, FileChangeProposal.ApprovalState.APPROVED);

        ChangePlanEngine.ApplyResult applyResult = engine.applyApprovedPlan(ws, plan, true, null);
        assertFalse(applyResult.hasWarnings());

        ProjectContextSnapshot scanned = new ProjectContextScanner().scanWorkspace(ws, null);
        assertTrue(scanned.getPermissions().contains("android.permission.INTERNET"));
        assertTrue(scanned.getActivities().contains("MainActivity"));
        assertTrue(scanned.getActivities().contains("com.demo.shoppay.CartActivity"));
        assertFalse(scanned.getActivities().contains("com.demo.shoppay.MainActivity"));
        assertTrue(scanned.getLayouts().contains("main.xml"));
        assertTrue(scanned.getLayouts().contains("cart.xml"));
    }
}
