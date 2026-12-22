package pro.sketchware.ai.prompt;

import org.junit.Test;

import java.util.List;

import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ChatMessage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PromptComposerTest {

    @Test
    public void composeMessages_includesSystemPromptCustomInstructionsModeAndProjectSummary() {
        ProjectSummaryReader.ProjectSummary summary = new ProjectSummaryReader.ProjectSummary(
                "601",
                "ShopDemo",
                "Shop App",
                "com.example.shop",
                "1.2.0",
                "26",
                "34",
                true,
                List.of("MainActivity.java", "CartAdapter.java"),
                List.of("android.permission.INTERNET"),
                true
        );

        PromptComposer composer = new PromptComposer(projectId -> summary);
        AiStudioSettings settings = new AiStudioSettings.Builder()
                .systemPrompt("Base studio prompt.")
                .customInstructions("Always use ViewBinding and Java 17.")
                .build();

        List<ChatMessage> composed = composer.composeMessages(
                settings,
                AiGenerationMode.FIX_ERRORS,
                "601",
                List.of(ChatMessage.user("Why does CartAdapter fail to compile?"))
        );

        assertEquals(2, composed.size());
        assertEquals(ChatMessage.Role.SYSTEM, composed.get(0).getRole());
        String sys = composed.get(0).getContent();
        assertTrue(sys.contains("Base studio prompt."));
        assertTrue(sys.contains("Always use ViewBinding and Java 17."));
        assertTrue(sys.contains("Fix Build Errors"));
        assertTrue(sys.contains("com.example.shop"));
        assertTrue(sys.contains("MainActivity.java"));
        assertTrue(sys.contains("android.permission.INTERNET"));
        assertTrue(sys.contains("Last compile log exists"));

        assertEquals(ChatMessage.Role.USER, composed.get(1).getRole());
        assertEquals("Why does CartAdapter fail to compile?", composed.get(1).getContent());
    }

    @Test
    public void composeMessages_truncatesOldestHistoryAndSkipsEmptyErrorTurn() {
        PromptComposer composer = new PromptComposer(projectId -> null, 3, 1024);
        List<ChatMessage> history = List.of(
                ChatMessage.system("stale system"),
                ChatMessage.user("turn 1"),
                ChatMessage.assistant("reply 1"),
                ChatMessage.user("turn 2"),
                new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, "")
                        .status(ChatMessage.Status.ERROR)
                        .errorMessage("HTTP 500")
                        .build(),
                ChatMessage.assistant("reply 2"),
                ChatMessage.user("turn 3")
        );

        List<ChatMessage> composed = composer.composeMessages(
                AiStudioSettings.defaults(),
                AiGenerationMode.EDIT_APP,
                "602",
                history
        );

        // 1 generated system prompt + newest 3 valid non-system messages: turn 2, reply 2, turn 3
        assertEquals(4, composed.size());
        assertEquals(ChatMessage.Role.SYSTEM, composed.get(0).getRole());
        assertTrue(composed.get(0).getContent().contains("Active Project ID: 602"));
        assertEquals("turn 2", composed.get(1).getContent());
        assertEquals("reply 2", composed.get(2).getContent());
        assertEquals("turn 3", composed.get(3).getContent());

        for (int i = 1; i < composed.size(); i++) {
            assertFalse("stale system".equals(composed.get(i).getContent()));
        }
    }

    @Test
    public void composeMessages_respectsCharBudgetWhileKeepingLatestMessage() {
        PromptComposer composer = new PromptComposer(projectId -> null, 10, 1024);
        String bigOld = "a".repeat(900);
        String latest = "b".repeat(400);

        List<ChatMessage> composed = composer.composeMessages(
                AiStudioSettings.defaults(),
                AiGenerationMode.GENERAL_CHAT,
                null,
                List.of(
                        ChatMessage.user(bigOld),
                        ChatMessage.user(latest)
                )
        );

        assertEquals(2, composed.size());
        assertEquals(latest, composed.get(1).getContent());
    }
}
