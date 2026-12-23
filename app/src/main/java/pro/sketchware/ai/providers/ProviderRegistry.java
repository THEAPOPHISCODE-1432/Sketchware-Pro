package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.providers.adapters.AnthropicClaudeAdapter;
import pro.sketchware.ai.providers.adapters.AntigemBridgeAdapter;
import pro.sketchware.ai.providers.adapters.GitHubCopilotAdapter;
import pro.sketchware.ai.providers.adapters.GitLabAdapter;
import pro.sketchware.ai.providers.adapters.GoogleAntigravityAdapter;
import pro.sketchware.ai.providers.adapters.GoogleGeminiAdapter;
import pro.sketchware.ai.providers.adapters.OpenAiProviderAdapter;

/**
 * Registry mapping every supported {@link ProviderType} to its isolated {@link ProviderAdapter}.
 */
public final class ProviderRegistry {

    private final Map<ProviderType, ProviderAdapter> adapters = new LinkedHashMap<>();

    public ProviderRegistry() {
        register(new GoogleAntigravityAdapter());
        register(new AnthropicClaudeAdapter());
        register(new OpenAiProviderAdapter(ProviderType.OPENAI));
        register(new GoogleGeminiAdapter());
        register(new GitHubCopilotAdapter());
        register(new GitLabAdapter());
        register(new AntigemBridgeAdapter());
        register(new OpenAiProviderAdapter(ProviderType.CUSTOM_COMPATIBLE));
    }

    public void register(@NonNull ProviderAdapter adapter) {
        adapters.put(adapter.getProviderType(), adapter);
    }

    @NonNull
    public ProviderAdapter getAdapter(@NonNull ProviderType type) {
        ProviderAdapter found = adapters.get(type);
        return found != null ? found : adapters.get(ProviderType.CUSTOM_COMPATIBLE);
    }

    @NonNull
    public ProviderAdapter getAdapter(@NonNull AiProviderConfig config) {
        return getAdapter(config.getProviderType());
    }

    @NonNull
    public List<ProviderAdapter> listAdapters() {
        return Collections.unmodifiableList(new ArrayList<>(adapters.values()));
    }

    @NonNull
    public List<ProviderMetadata> listAvailableProviders() {
        List<ProviderMetadata> out = new ArrayList<>();
        for (ProviderAdapter adapter : adapters.values()) {
            out.add(adapter.getMetadata());
        }
        return Collections.unmodifiableList(out);
    }
}
