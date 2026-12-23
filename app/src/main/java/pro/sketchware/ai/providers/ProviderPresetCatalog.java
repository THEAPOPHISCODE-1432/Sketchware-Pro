package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;

import java.util.List;

import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderPreset;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.model.ReasoningEffort;

/**
 * Curated official & community compatible endpoint catalog for 1-tap configuration
 * (inspired by AntiGem's OpenCode & DeepSeek Harness multi-provider libraries).
 */
public final class ProviderPresetCatalog {

    public static final class PresetEntry {
        public final String label;
        public final String providerName;
        public final ProviderType providerType;
        public final ProviderPreset presetMode;
        public final String baseUrl;
        public final String chatPath;
        public final String modelsPath;
        public final String defaultModel;
        public final AuthType authType;
        public final ProviderAuthMethod authMethod;
        public final boolean allowLocalCleartext;
        public final ReasoningEffort defaultEffort;

        public PresetEntry(String label,
                           String providerName,
                           ProviderType providerType,
                           ProviderPreset presetMode,
                           String baseUrl,
                           String chatPath,
                           String modelsPath,
                           String defaultModel,
                           AuthType authType,
                           ProviderAuthMethod authMethod,
                           boolean allowLocalCleartext,
                           ReasoningEffort defaultEffort) {
            this.label = label;
            this.providerName = providerName;
            this.providerType = providerType;
            this.presetMode = presetMode;
            this.baseUrl = baseUrl;
            this.chatPath = chatPath;
            this.modelsPath = modelsPath;
            this.defaultModel = defaultModel;
            this.authType = authType;
            this.authMethod = authMethod;
            this.allowLocalCleartext = allowLocalCleartext;
            this.defaultEffort = defaultEffort;
        }
    }

    private static final List<PresetEntry> PRESETS = List.of(
            new PresetEntry("OpenRouter (openrouter.ai)", "OpenRouter", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "https://openrouter.ai/api/v1",
                    "chat/completions", "models", "openai/gpt-4o-mini",
                    AuthType.BEARER_TOKEN, ProviderAuthMethod.BEARER_TOKEN, false, ReasoningEffort.DEFAULT),
            new PresetEntry("DeepSeek Chat (api.deepseek.com)", "DeepSeek Chat", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "https://api.deepseek.com/v1",
                    "chat/completions", "models", "deepseek-chat",
                    AuthType.BEARER_TOKEN, ProviderAuthMethod.BEARER_TOKEN, false, ReasoningEffort.DEFAULT),
            new PresetEntry("DeepSeek Reasoner (R1)", "DeepSeek Reasoner", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "https://api.deepseek.com/v1",
                    "chat/completions", "models", "deepseek-reasoner",
                    AuthType.BEARER_TOKEN, ProviderAuthMethod.BEARER_TOKEN, false, ReasoningEffort.MEDIUM),
            new PresetEntry("Groq (api.groq.com)", "Groq", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "https://api.groq.com/openai/v1",
                    "chat/completions", "models", "llama-3.3-70b-versatile",
                    AuthType.BEARER_TOKEN, ProviderAuthMethod.BEARER_TOKEN, false, ReasoningEffort.DEFAULT),
            new PresetEntry("Ollama Local (127.0.0.1:11434)", "Ollama Local", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "http://127.0.0.1:11434/v1",
                    "chat/completions", "models", "qwen2.5-coder:7b",
                    AuthType.NONE, ProviderAuthMethod.NONE, true, ReasoningEffort.DEFAULT),
            new PresetEntry("LM Studio Local (127.0.0.1:1234)", "LM Studio", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "http://127.0.0.1:1234/v1",
                    "chat/completions", "models", "local-model",
                    AuthType.NONE, ProviderAuthMethod.NONE, true, ReasoningEffort.DEFAULT),
            new PresetEntry("Mistral AI (api.mistral.ai)", "Mistral AI", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "https://api.mistral.ai/v1",
                    "chat/completions", "models", "codestral-latest",
                    AuthType.BEARER_TOKEN, ProviderAuthMethod.BEARER_TOKEN, false, ReasoningEffort.DEFAULT),
            new PresetEntry("xAI Grok (api.x.ai)", "xAI Grok", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "https://api.x.ai/v1",
                    "chat/completions", "models", "grok-3-mini",
                    AuthType.BEARER_TOKEN, ProviderAuthMethod.BEARER_TOKEN, false, ReasoningEffort.DEFAULT),
            new PresetEntry("HuggingFace Router (router.huggingface.co)", "HuggingFace Router", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "https://router.huggingface.co/v1",
                    "chat/completions", "models", "Qwen/Qwen2.5-Coder-32B-Instruct",
                    AuthType.BEARER_TOKEN, ProviderAuthMethod.BEARER_TOKEN, false, ReasoningEffort.DEFAULT),
            new PresetEntry("Azure AI Foundry (models.inference.ai.azure.com)", "Azure AI Foundry", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.OPENAI_COMPATIBLE, "https://models.inference.ai.azure.com",
                    "chat/completions", "models", "gpt-4o",
                    AuthType.BEARER_TOKEN, ProviderAuthMethod.BEARER_TOKEN, false, ReasoningEffort.DEFAULT),
            new PresetEntry("Custom OpenAI-Compatible URL", "Custom AI", ProviderType.CUSTOM_COMPATIBLE,
                    ProviderPreset.CUSTOM_URL, "https://api.openai.com/v1",
                    "chat/completions", "models", "gpt-4o-mini",
                    AuthType.BEARER_TOKEN, ProviderAuthMethod.BEARER_TOKEN, false, ReasoningEffort.DEFAULT)
    );

    private ProviderPresetCatalog() {
    }

    @NonNull
    public static List<PresetEntry> listPresets() {
        return PRESETS;
    }

    @NonNull
    public static String[] getPresetLabels() {
        String[] labels = new String[PRESETS.size()];
        for (int i = 0; i < PRESETS.size(); i++) {
            labels[i] = PRESETS.get(i).label;
        }
        return labels;
    }
}
