package pro.sketchware.ai.network;

import androidx.annotation.NonNull;

import pro.sketchware.ai.model.ChatMessage;

/**
 * Streaming and completion callbacks for {@link OpenAiChatClient}.
 */
public interface AiChatListener {

    final class UsageInfo {
        public final int promptTokens;
        public final int completionTokens;
        public final int totalTokens;

        public UsageInfo(int promptTokens, int completionTokens, int totalTokens) {
            this.promptTokens = promptTokens;
            this.completionTokens = completionTokens;
            this.totalTokens = totalTokens;
        }
    }

    default void onStarted() {
    }

    void onDelta(@NonNull String textDelta);

    void onComplete(@NonNull ChatMessage assistantMessage, @NonNull UsageInfo usage);

    void onCancelled(@NonNull String partialContent);

    void onError(@NonNull String sanitizedError, int httpCode);
}
