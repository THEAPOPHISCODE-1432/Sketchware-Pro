package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.Map;

import okhttp3.OkHttpClient;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;

/**
 * Unified provider protocol interface implemented by isolated adapters (OpenAI, Anthropic Claude,
 * Google Gemini, Google Antigravity Interactions API, GitHub / Copilot, Custom Compatible).
 */
public interface ProviderAdapter {

    @NonNull
    ProviderType getProviderType();

    @NonNull
    ProviderMetadata getMetadata();

    @NonNull
    ProviderConnectionTester.ConnectionResult testConnection(
            @NonNull AiProviderConfig config,
            @Nullable String credential,
            @Nullable Map<String, String> customHeaders,
            @NonNull OkHttpClient httpClient
    );

    @NonNull
    List<ProviderModelInfo> listSupportedModels(
            @NonNull AiProviderConfig config,
            @Nullable String credential,
            @Nullable Map<String, String> customHeaders,
            @NonNull OkHttpClient httpClient
    );

    void executeChat(
            @NonNull AiProviderConfig config,
            @Nullable String credential,
            @Nullable Map<String, String> customHeaders,
            @NonNull AiChatRequest request,
            @NonNull AiChatHandle handle,
            @NonNull OkHttpClient httpClient,
            @NonNull AiChatListener listener
    );
}
