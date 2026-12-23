package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiProviderError;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;

/**
 * Tracks curated official capabilities and live discovered models per provider configuration.
 */
public final class ModelRegistry {

    private final Map<String, List<ProviderModelInfo>> discoveredCache = new ConcurrentHashMap<>();

    public List<ProviderModelInfo> getDefaultModels(@NonNull ProviderType type) {
        List<ProviderModelInfo> list = new ArrayList<>();
        switch (type) {
            case GOOGLE_ANTIGRAVITY:
                list.add(new ProviderModelInfo("gemini-2.5-flash", "Gemini 2.5 Flash",
                        type, true, true, true, 1_000_000, 65_536, true,
                        List.of("off", "low", "medium", "high"), "curated",
                        "Low-latency coding, UI & chat via Gemini API"));
                list.add(new ProviderModelInfo("gemini-2.5-pro", "Gemini 2.5 Pro",
                        type, true, true, true, 1_000_000, 65_536, true,
                        List.of("low", "medium", "high"), "curated",
                        "Deep Android architecture & reasoning"));
                list.add(new ProviderModelInfo("gemini-2.0-flash", "Gemini 2.0 Flash",
                        type, true, true, true, 1_000_000,
                        "Fast multimodal layout & code assistant"));
                break;
            case ANTHROPIC_CLAUDE:
                list.add(new ProviderModelInfo("claude-sonnet-4-20250514", "Claude Sonnet 4",
                        type, true, true, true, 200_000,
                        "Balanced agentic coding & Java/XML refactoring"));
                list.add(new ProviderModelInfo("claude-opus-4-20250514", "Claude Opus 4",
                        type, true, true, true, 200_000,
                        "Complex multi-file architecture & diagnostics"));
                list.add(new ProviderModelInfo("claude-3-7-sonnet-20250219", "Claude 3.7 Sonnet",
                        type, true, true, true, 200_000,
                        "Structured code generation"));
                list.add(new ProviderModelInfo("claude-3-5-haiku-20241022", "Claude 3.5 Haiku",
                        type, true, true, true, 200_000,
                        "Fast explanations & quick patches"));
                break;
            case OPENAI:
                list.add(new ProviderModelInfo("gpt-4o", "GPT-4o",
                        type, true, true, true, 128_000,
                        "Multimodal flagship OpenAI API model"));
                list.add(new ProviderModelInfo("gpt-4o-mini", "GPT-4o mini",
                        type, true, true, true, 128_000,
                        "Fast, cost-efficient Android code generation"));
                list.add(new ProviderModelInfo("gpt-4.1", "GPT-4.1",
                        type, true, true, true, 1_000_000,
                        "Long-context project-wide refactoring"));
                list.add(new ProviderModelInfo("o3-mini", "o3-mini",
                        type, true, true, false, 200_000,
                        "Focused reasoning for compiler diagnostics"));
                break;
            case GOOGLE_GEMINI:
                list.add(new ProviderModelInfo("gemini-2.5-flash", "Gemini 2.5 Flash",
                        type, true, true, true, 1_000_000, 65_536, true,
                        List.of("off", "low", "medium", "high"), "curated",
                        "High-speed coding & Material 3 generation"));
                list.add(new ProviderModelInfo("gemini-2.5-pro", "Gemini 2.5 Pro",
                        type, true, true, true, 1_000_000, 65_536, true,
                        List.of("low", "medium", "high"), "curated",
                        "Advanced full-app generation & debugging"));
                list.add(new ProviderModelInfo("gemini-2.0-flash", "Gemini 2.0 Flash",
                        type, true, true, true, 1_000_000,
                        "Fast multimodal layout & code assistant"));
                break;
            case GITLAB:
            case ANTIGEM_BRIDGE:
                break;
            case GITHUB_COPILOT:
                list.add(new ProviderModelInfo("gpt-4o", "GPT-4o (Compatible Endpoint)",
                        type, true, true, true, 128_000,
                        "Requires user-supplied official inference endpoint"));
                list.add(new ProviderModelInfo("claude-sonnet-4", "Claude Sonnet 4 (Compatible Endpoint)",
                        type, true, true, false, 200_000,
                        "Requires user-supplied official inference endpoint"));
                break;
            case CUSTOM_COMPATIBLE:
            default:
                list.add(new ProviderModelInfo("gpt-4o-mini", "GPT-4o mini (Default)",
                        type, true, true, false, 128_000,
                        "Default OpenAI-compatible identifier"));
                list.add(new ProviderModelInfo("llama-3.3-70b-versatile", "Llama 3.3 70B",
                        type, true, true, false, 128_000,
                        "Groq / OpenRouter compatible model"));
                break;
        }
        return Collections.unmodifiableList(list);
    }

    public void cacheDiscoveredModels(@NonNull String providerId, @NonNull List<ProviderModelInfo> discovered) {
        if (!discovered.isEmpty()) {
            discoveredCache.put(providerId, Collections.unmodifiableList(new ArrayList<>(discovered)));
        }
    }

    public void clearCache(@NonNull String providerId) {
        discoveredCache.remove(providerId);
    }

    @NonNull
    public List<ProviderModelInfo> getModelsForProvider(@NonNull AiProviderConfig config) {
        Map<String, ProviderModelInfo> merged = new LinkedHashMap<>();
        List<ProviderModelInfo> cached = discoveredCache.get(config.getId());
        if (cached != null) {
            for (ProviderModelInfo info : cached) {
                merged.put(info.getId(), info);
            }
        }
        for (ProviderModelInfo def : getDefaultModels(config.getProviderType())) {
            merged.putIfAbsent(def.getId(), def);
        }
        if (!config.getModelId().isEmpty()) {
            merged.putIfAbsent(config.getModelId(), new ProviderModelInfo(
                    config.getModelId(),
                    config.getModelId(),
                    config.getProviderType(),
                    config.isStreamingEnabled(),
                    true,
                    false,
                    config.getMaxTokens(),
                    "Configured model"
            ));
        }
        return Collections.unmodifiableList(new ArrayList<>(merged.values()));
    }

    @Nullable
    public AiProviderError validateModelSelection(@NonNull AiProviderConfig config, @Nullable String requestedModelId) {
        String effective = requestedModelId != null && !requestedModelId.trim().isEmpty()
                ? requestedModelId.trim()
                : config.getModelId().trim();
        if (effective.isEmpty()) {
            return ErrorHandler.unsupportedModel(
                    config.getProviderType(), "", "No model identifier configured");
        }
        List<ProviderModelInfo> cached = discoveredCache.get(config.getId());
        if (cached != null && !cached.isEmpty()) {
            for (ProviderModelInfo info : cached) {
                if (effective.equals(info.getId())) {
                    return null;
                }
            }
            return ErrorHandler.unsupportedModel(
                    config.getProviderType(),
                    effective,
                    "Model is not in the server's discovered model catalog (" + cached.size() + " available)"
            );
        }
        return null;
    }

    @Nullable
    public ProviderModelInfo findAlternateModel(@NonNull AiProviderConfig config,
                                                @Nullable String currentModelId) {
        String current = currentModelId != null ? currentModelId.trim() : config.getModelId().trim();
        List<ProviderModelInfo> candidates = getModelsForProvider(config);
        ProviderModelInfo preferredFast = null;
        ProviderModelInfo firstOther = null;
        for (ProviderModelInfo info : candidates) {
            String id = info.getId();
            if (id.isEmpty() || id.equals(current)) {
                continue;
            }
            if (firstOther == null) {
                firstOther = info;
            }
            String lower = id.toLowerCase(java.util.Locale.ROOT);
            if (!lower.contains("preview") && (lower.contains("flash")
                    || lower.contains("mini") || lower.contains("haiku"))) {
                preferredFast = info;
                break;
            }
        }
        return preferredFast != null ? preferredFast : firstOther;
    }
}
