package pro.sketchware.ai.chat;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.List;

import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.ChatConversation;
import pro.sketchware.ai.model.ChatMessage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ChatHistoryRepositoryTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void saveAndList_filtersByProjectDerivesTitleAndSortsNewestFirst() throws Exception {
        ChatHistoryRepository repo = new ChatHistoryRepository(
                new ChatHistoryRepository.FileConversationStorage(tempFolder.getRoot())
        );

        ChatConversation first = repo.createConversation("601", AiGenerationMode.CREATE_APP);
        String longPrompt = "Build a complete Material 3 fitness tracking app with offline SQLite storage";
        first = repo.saveConversation(first.toBuilder()
                .messages(List.of(
                        ChatMessage.user(longPrompt),
                        ChatMessage.assistant("Here is your architecture.")
                ))
                .build());

        Thread.sleep(5);

        ChatConversation second = repo.createConversation("601", AiGenerationMode.FIX_ERRORS);
        second = repo.saveConversation(second.toBuilder()
                .messages(List.of(ChatMessage.user("Fix manifest")))
                .build());

        repo.createConversation("999", AiGenerationMode.GENERAL_CHAT);
        repo.createConversation(null, AiGenerationMode.GENERAL_CHAT);

        List<ChatConversation> project601 = repo.listConversations("601");
        assertEquals(2, project601.size());
        assertEquals(second.getId(), project601.get(0).getId());
        assertEquals("Fix manifest", project601.get(0).getTitle());
        assertEquals(first.getId(), project601.get(1).getId());
        assertTrue(project601.get(1).getTitle().endsWith("..."));
        assertTrue(project601.get(1).getTitle().length() <= 51);
        assertEquals(2, project601.get(1).getMessages().size());

        List<ChatConversation> globalList = repo.listConversations("");
        assertEquals(1, globalList.size());
    }

    @Test
    public void deleteConversation_removesPersistedFile() {
        ChatHistoryRepository repo = new ChatHistoryRepository(
                new ChatHistoryRepository.FileConversationStorage(tempFolder.getRoot())
        );
        ChatConversation conv = repo.createConversation("601", AiGenerationMode.GENERATE_XML);
        assertNotNull(repo.getConversation(conv.getId()));

        repo.deleteConversation(conv.getId());
        assertNull(repo.getConversation(conv.getId()));
        assertTrue(repo.listConversations("601").isEmpty());
    }

    @Test(expected = IllegalArgumentException.class)
    public void fileStorage_rejectsPathTraversalKeys() {
        ChatHistoryRepository.FileConversationStorage storage =
                new ChatHistoryRepository.FileConversationStorage(tempFolder.getRoot());
        storage.write("../escape", "{}");
    }
}
