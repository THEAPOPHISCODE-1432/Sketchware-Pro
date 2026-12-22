package pro.sketchware.ai.prompt;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ChatMessage;

/**
 * Composes bounded, project-aware OpenAI message lists from studio settings,
 * active generation mode, project metadata, and multi-turn conversation history.
 */
public final class PromptComposer {

    public static final int DEFAULT_MAX_HISTORY_MESSAGES = 24;
    public static final int DEFAULT_MAX_HISTORY_CHARS = 32_000;

    private final ProjectSummaryReader.SummarySource summarySource;
    private final int maxHistoryMessages;
    private final int maxHistoryChars;

    public PromptComposer(@NonNull ProjectSummaryReader.SummarySource summarySource) {
        this(summarySource, DEFAULT_MAX_HISTORY_MESSAGES, DEFAULT_MAX_HISTORY_CHARS);
    }

    public PromptComposer(@NonNull ProjectSummaryReader.SummarySource summarySource,
                          int maxHistoryMessages,
                          int maxHistoryChars) {
        this.summarySource = summarySource;
        this.maxHistoryMessages = Math.max(2, maxHistoryMessages);
        this.maxHistoryChars = Math.max(1024, maxHistoryChars);
    }

    public List<ChatMessage> composeMessages(@NonNull AiStudioSettings settings,
                                             @NonNull AiGenerationMode mode,
                                             @Nullable String projectId,
                                             @NonNull List<ChatMessage> conversationHistory) {
        List<ChatMessage> result = new ArrayList<>();
        result.add(ChatMessage.system(buildSystemPrompt(settings, mode, projectId)));

        List<ChatMessage> selectedReverse = new ArrayList<>();
        int charBudget = maxHistoryChars;
        for (int i = conversationHistory.size() - 1; i >= 0; i--) {
            if (selectedReverse.size() >= maxHistoryMessages) {
                break;
            }
            ChatMessage msg = conversationHistory.get(i);
            if (msg.getRole() == ChatMessage.Role.SYSTEM) {
                continue;
            }
            if ((msg.getStatus() == ChatMessage.Status.ERROR || msg.getStatus() == ChatMessage.Status.CANCELLED)
                    && msg.getContent().trim().isEmpty()) {
                continue;
            }
            int len = msg.getContent().length();
            if (!selectedReverse.isEmpty() && len > charBudget) {
                break;
            }
            charBudget -= len;
            selectedReverse.add(msg);
        }
        Collections.reverse(selectedReverse);
        result.addAll(selectedReverse);
        return result;
    }

    public String buildSystemPrompt(@NonNull AiStudioSettings settings,
                                    @NonNull AiGenerationMode mode,
                                    @Nullable String projectId) {
        StringBuilder sb = new StringBuilder();
        String basePrompt = settings.getSystemPrompt().trim();
        if (basePrompt.isEmpty()) {
            basePrompt = AiStudioSettings.DEFAULT_SYSTEM_PROMPT;
        }
        sb.append(basePrompt);

        String custom = settings.getCustomInstructions().trim();
        if (!custom.isEmpty()) {
            sb.append("\n\nUser Custom Instructions:\n").append(custom);
        }

        sb.append("\n\nActive Mode: ").append(mode.getDisplayName())
                .append(" — ").append(mode.getPromptDirective());

        ProjectSummaryReader.ProjectSummary summary = summarySource.readSummary(projectId);
        if (summary != null) {
            sb.append("\n\n").append(summary.toPromptBlock());
        } else if (projectId != null && !projectId.trim().isEmpty()) {
            sb.append("\n\nActive Project ID: ").append(projectId.trim())
                    .append(" (project metadata not loaded yet)");
        }
        return sb.toString();
    }
}
