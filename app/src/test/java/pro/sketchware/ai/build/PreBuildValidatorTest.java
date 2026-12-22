package pro.sketchware.ai.build;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import pro.sketchware.ai.model.PreBuildReport;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PreBuildValidatorTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private ProjectWorkspace createWorkspaceWith(String javaContent, String layoutName, String layoutXml)
            throws Exception {
        File dataDir = tempFolder.newFolder();
        File bakDir = tempFolder.newFolder();
        File javaDir = new File(dataDir, "files/java");
        File layoutDir = new File(dataDir, "files/resource/layout");
        assertTrue(javaDir.mkdirs());
        assertTrue(layoutDir.mkdirs());

        Files.writeString(new File(javaDir, "MainActivity.java").toPath(), javaContent, StandardCharsets.UTF_8);
        Files.writeString(new File(layoutDir, layoutName).toPath(), layoutXml, StandardCharsets.UTF_8);
        Files.writeString(new File(dataDir, "permission").toPath(),
                "[\"android.permission.INTERNET\"]", StandardCharsets.UTF_8);

        return ProjectWorkspace.forDirectory("710", dataDir, null, bakDir);
    }

    @Test
    public void validate_passesValidProjectWorkspace() throws Exception {
        ProjectWorkspace ws = createWorkspaceWith(
                "package com.example.valid;\npublic class MainActivity { void ok() {} }\n",
                "main.xml",
                "<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"/>"
        );
        ProjectContextScanner.MetadataAdapter meta = id -> new ProjectContextScanner.MetadataInfo(
                "Valid App", "Valid", "com.example.valid", "1.0", "1",
                "26", "34", true, true, List.of("MainActivity"), List.of("main.xml"), false
        );

        PreBuildReport report = new PreBuildValidator().validate(ws, meta);
        assertTrue(report.isPassed());
        assertTrue(report.getErrors().isEmpty());
    }

    @Test
    public void validate_detectsUppercaseResourceNameMalformedXmlAndPackageMismatch() throws Exception {
        ProjectWorkspace ws = createWorkspaceWith(
                "package com.wrong.pkg;\npublic class MainActivity { void broken() { \n",
                "Bad-UpperCase.xml",
                "<LinearLayout><TextView></LinearLayout>"
        );
        Files.writeString(new File(ws.getDataDir(), "local_library").toPath(),
                "[{\"name\":\"../badlib\"}]", StandardCharsets.UTF_8);
        File injDir = new File(ws.getDataDir(), "Injection/androidmanifest");
        assertTrue(injDir.mkdirs());
        Files.writeString(new File(injDir, "attributes.json").toPath(), "{not-json", StandardCharsets.UTF_8);

        ProjectContextScanner.MetadataAdapter meta = id -> new ProjectContextScanner.MetadataInfo(
                "Bad App", "Bad", "com.example.expected", "1.0", "1",
                "34", "28", false, false, List.of("MainActivity"), List.of(), false
        );

        PreBuildReport report = new PreBuildValidator().validate(ws, meta);
        assertFalse(report.isPassed());
        String summary = report.formatSummary();
        assertTrue(summary.contains("lowercase"));
        assertTrue(summary.contains("Invalid XML"));
        assertTrue(summary.contains("Unclosed '{'"));
        assertTrue(summary.contains("does not match project package"));
        assertTrue(summary.contains("targetSdk (28) is lower than minSdk (34)"));
        assertTrue(summary.contains("Invalid local library identifier"));
        assertTrue(summary.contains("Invalid JSON"));
    }
}
