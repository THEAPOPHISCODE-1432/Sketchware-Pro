package pro.sketchware.ai.context;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.List;

import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.model.ProjectMemory;
import pro.sketchware.ai.prompt.PromptComposer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ProjectContextAndMemoryTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void memoryStore_syncPreservesInstructionsAndHistoryAndClearResets() {
        ProjectMemoryStore store = new ProjectMemoryStore(
                new ProjectMemoryStore.FileMemoryStorage(tempFolder.getRoot())
        );

        store.updateCustomInstructions("601", "Use Material 3 components and ViewBinding everywhere.");
        store.recordApprovedModification(
                "601",
                new ProjectMemory.ApprovedModificationRecord(
                        1000L,
                        "Added profile card",
                        List.of("files/resource/layout/profile.xml"),
                        "backup_601.zip"
                )
        );

        ProjectContextSnapshot snap = new ProjectContextSnapshot.Builder()
                .projectId("601")
                .appName("ShopDemo")
                .packageName("com.example.shop")
                .minSdk("26")
                .targetSdk("34")
                .viewBindingEnabled(true)
                .activities(List.of("MainActivity", "ProfileActivity"))
                .layouts(List.of("main.xml", "profile.xml"))
                .permissions(List.of("android.permission.INTERNET"))
                .libraries(List.of("gson-local"))
                .build();

        ProjectMemory synced = store.syncFromSnapshot(snap);
        assertEquals("com.example.shop", synced.getPackageName());
        assertEquals(List.of("MainActivity", "ProfileActivity"), synced.getActivities());
        assertEquals(List.of("gson-local"), synced.getDependencies());
        assertEquals("Use Material 3 components and ViewBinding everywhere.", synced.getCustomInstructions());
        assertEquals(1, synced.getApprovedModifications().size());

        PromptComposer composer = new PromptComposer(id -> null, store);
        List<ChatMessage> composed = composer.composeMessages(
                AiStudioSettings.defaults(),
                AiGenerationMode.EDIT_APP,
                "601",
                List.of(ChatMessage.user("Update profile screen"))
        );
        String sys = composed.get(0).getContent();
        assertTrue(sys.contains("Use Material 3 components"));
        assertTrue(sys.contains("Added profile card"));

        store.clearMemory("601");
        ProjectMemory cleared = store.getMemory("601");
        assertTrue(cleared.getCustomInstructions().isEmpty());
        assertTrue(cleared.getApprovedModifications().isEmpty());
        assertTrue(cleared.getArchitectureSummary().isEmpty());
    }

    @Test
    public void javaXmlSymbolInspector_detectsValidAndBrokenStructures() {
        String validJava = ""
                + "package com.demo.app;\n"
                + "public class CartHelper {\n"
                + "    // closing } inside comment must not fail\n"
                + "    public String format(int count) {\n"
                + "        return \"{\\\"count\\\":\" + count + \"}\";\n"
                + "    }\n"
                + "}\n";
        assertNull(JavaXmlSymbolInspector.validateJavaDelimiters("files/java/CartHelper.java", validJava));

        var javaSymbols = JavaXmlSymbolInspector.inspectJava("files/java/CartHelper.java", validJava);
        assertEquals("com.demo.app", javaSymbols.getPackageOrRootTag());
        assertEquals(List.of("CartHelper"), javaSymbols.getClassNames());
        assertEquals(List.of("format(int count)"), javaSymbols.getMethodSignatures());

        String brokenJava = "package com.demo;\npublic class Broken {\n  void run() {\n";
        assertTrue(JavaXmlSymbolInspector.validateJavaDelimiters("Broken.java", brokenJava).contains("Unclosed '{'"));

        String validXml = "<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\">\n"
                + "  <TextView android:id=\"@+id/title_text\"/>\n"
                + "</LinearLayout>";
        assertNull(JavaXmlSymbolInspector.validateXmlWellFormedness("main.xml", validXml));
        var xmlSymbols = JavaXmlSymbolInspector.inspectXml("main.xml", validXml);
        assertEquals("LinearLayout", xmlSymbols.getPackageOrRootTag());
        assertEquals(List.of("title_text"), xmlSymbols.getXmlViewIds());

        String badXml = "<LinearLayout><TextView></LinearLayout>";
        assertFalse(JavaXmlSymbolInspector.validateXmlWellFormedness("bad.xml", badXml).isEmpty());
    }
}
