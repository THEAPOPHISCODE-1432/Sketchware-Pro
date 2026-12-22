package pro.sketchware.ai.generator;

import org.junit.Test;

import java.util.List;

import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.project.AiFileEditParser;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AppGenerationAndPresetsTest {

    @Test
    public void parseAppResponse_mergesPermissionsAndFiltersMainActivity() {
        String raw = ""
                + "```json\n"
                + "{\n"
                + "  \"summary\": \"Dashboard\",\n"
                + "  \"appName\": \"FitTrack\",\n"
                + "  \"packageName\": \"com.fit.app\",\n"
                + "  \"permissions\": [\"android.permission.POST_NOTIFICATIONS\"],\n"
                + "  \"activities\": [\"MainActivity\", \"com.fit.app.StatsActivity\"],\n"
                + "  \"changes\": [\n"
                + "    {\"action\":\"create\",\"path\":\"files/java/MainActivity.java\",\"reason\":\"Main\",\"content\":\"class MainActivity {}\"}\n"
                + "  ]\n"
                + "}\n"
                + "```";

        AppGenerationParser.ParsedAppBlueprint blueprint = AppGenerationParser.parseAppResponse(
                raw,
                List.of("android.permission.INTERNET"),
                List.of("com.fit.app.LoginActivity")
        );

        assertNull(blueprint.parseError);
        assertEquals(3, blueprint.fileSpecs.size());

        AiFileEditParser.AiEditSpec permSpec = blueprint.fileSpecs.get(1);
        assertEquals("permission", permSpec.path);
        assertTrue(permSpec.content.contains("android.permission.INTERNET"));
        assertTrue(permSpec.content.contains("android.permission.POST_NOTIFICATIONS"));

        AiFileEditParser.AiEditSpec javaSpec = blueprint.fileSpecs.get(2);
        assertEquals("java", javaSpec.path);
        assertTrue(javaSpec.content.contains("com.fit.app.LoginActivity"));
        assertTrue(javaSpec.content.contains("com.fit.app.StatsActivity"));
        assertFalse(javaSpec.content.contains("\"MainActivity\""));
    }

    @Test
    public void codeGenerationPresets_coversDedicatedAssistantModes() {
        List<CodeGenerationPresets.Preset> presets = CodeGenerationPresets.getAssistantPresets();
        assertEquals(8, presets.size());
        assertEquals(AiGenerationMode.GENERATE_JAVA, CodeGenerationPresets.forMode(AiGenerationMode.GENERATE_JAVA).mode);
        assertEquals(AiGenerationMode.GENERATE_DATABASE, CodeGenerationPresets.forMode(AiGenerationMode.GENERATE_DATABASE).mode);
        assertEquals(AiGenerationMode.ADD_FEATURE, CodeGenerationPresets.forMode(AiGenerationMode.ADD_FEATURE).mode);
        assertFalse(CodeGenerationPresets.forMode(AiGenerationMode.EXPLAIN_CODE).requestsStructuredFiles);
        assertTrue(CodeGenerationPresets.forMode(AiGenerationMode.GENERATE_API).requestsStructuredFiles);
        assertTrue(CodeGenerationPresets.forMode(AiGenerationMode.ADD_FEATURE).requestsStructuredFiles);
    }
}
