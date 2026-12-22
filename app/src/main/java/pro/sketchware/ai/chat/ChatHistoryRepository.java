package pro.sketchware.ai.chat;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.ChatConversation;
import pro.sketchware.ai.model.ChatMessage;

/**
 * Persists multi-turn AI Studio conversations under app-private storage or an injectable storage backend.
 */
public final class ChatHistoryRepository {

    public interface ConversationStorage {
        List<String> listKeys();

        @Nullable
        String read(@NonNull String key);

        void write(@NonNull String key, @NonNull String content);

        void delete(@NonNull String key);
    }

    public static final class FileConversationStorage implements ConversationStorage {
        private static final Pattern SAFE_KEY = Pattern.compile("^[A-Za-z0-9_\\-]+$");
        private final File baseDir;

        public FileConversationStorage(@NonNull Context context) {
            this(new File(context.getApplicationContext().getFilesDir(), "ai_studio/conversations"));
        }

        public FileConversationStorage(@NonNull File baseDir) {
            this.baseDir = baseDir;
        }

        @Override
        public List<String> listKeys() {
            List<String> keys = new ArrayList<>();
            if (!baseDir.isDirectory()) return keys;
            File[] files = baseDir.listFiles((dir, name) -> name.endsWith(".json"));
            if (files == null) return keys;
            for (File f : files) {
                String name = f.getName();
                String key = name.substring(0, name.length() - 5);
                if (SAFE_KEY.matcher(key).matches()) {
                    keys.add(key);
                }
            }
            return keys;
        }

        @Override
        @Nullable
        public String read(@NonNull String key) {
            File target = resolveFile(key);
            if (!target.isFile()) return null;
            try {
                return Files.readString(target.toPath(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return null;
            }
        }

        @Override
        public void write(@NonNull String key, @NonNull String content) {
            File target = resolveFile(key);
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                throw new IllegalStateException("Cannot create conversation storage directory");
            }
            try {
                Files.writeString(target.toPath(), content, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to persist conversation", e);
            }
        }

        @Override
        public void delete(@NonNull String key) {
            File target = resolveFile(key);
            if (target.exists()) {
                target.delete();
            }
        }

        private File resolveFile(String key) {
            if (!SAFE_KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("Invalid conversation id: " + key);
            }
            return new File(baseDir, key + ".json");
        }
    }

    private final ConversationStorage storage;
    private final Gson gson = new Gson();
    private final Object lock = new Object();

    public ChatHistoryRepository(@NonNull Context context) {
        this(new FileConversationStorage(context));
    }

    public ChatHistoryRepository(@NonNull ConversationStorage storage) {
        this.storage = storage;
    }

    public ChatConversation createConversation(@Nullable String projectId, @NonNull AiGenerationMode mode) {
        ChatConversation conversation = new ChatConversation.Builder()
                .projectId(projectId != null ? projectId : "")
                .mode(mode)
                .build();
        saveConversation(conversation);
        return conversation;
    }

    public List<ChatConversation> listConversations(@Nullable String projectIdFilter) {
        synchronized (lock) {
            List<ChatConversation> list = new ArrayList<>();
            String normalizedFilter = projectIdFilter != null ? projectIdFilter.trim() : "";
            for (String key : storage.listKeys()) {
                ChatConversation conv = getConversation(key);
                if (conv != null && normalizedFilter.equals(conv.getProjectId())) {
                    list.add(conv);
                }
            }
            list.sort(Comparator.comparingLong(ChatConversation::getUpdatedAtMs).reversed());
            return list;
        }
    }

    @Nullable
    public ChatConversation getConversation(@NonNull String conversationId) {
        synchronized (lock) {
            String raw = storage.read(conversationId);
            if (raw == null || raw.trim().isEmpty()) {
                return null;
            }
            try {
                return gson.fromJson(raw, ChatConversation.class);
            } catch (RuntimeException e) {
                return null;
            }
        }
    }

    public ChatConversation saveConversation(@NonNull ChatConversation conversation) {
        String title = deriveTitleIfDefault(conversation);
        ChatConversation toSave = conversation.toBuilder()
                .title(title)
                .updatedAtMs(System.currentTimeMillis())
                .build();
        synchronized (lock) {
            storage.write(toSave.getId(), gson.toJson(toSave));
            return toSave;
        }
    }

    public void deleteConversation(@NonNull String conversationId) {
        synchronized (lock) {
            storage.delete(conversationId);
        }
    }

    private static String deriveTitleIfDefault(ChatConversation conversation) {
        if (!"New Conversation".equals(conversation.getTitle())) {
            return conversation.getTitle();
        }
        for (ChatMessage msg : conversation.getMessages()) {
            if (msg.getRole() == ChatMessage.Role.USER && !msg.getContent().trim().isEmpty()) {
                String clean = msg.getContent().replace('\n', ' ').trim();
                return clean.length() > 48 ? clean.substring(0, 48) + "..." : clean;
            }
        }
        return conversation.getTitle();
    }
}
