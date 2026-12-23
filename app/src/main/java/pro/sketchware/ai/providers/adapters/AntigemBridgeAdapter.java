package pro.sketchware.ai.providers.adapters;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import pro.sketchware.R;
import pro.sketchware.ai.accounts.BridgeHubClient;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiProviderError;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.network.AiHttpHeaders;
import pro.sketchware.ai.providers.ErrorHandler;
import pro.sketchware.ai.providers.ProviderAdapter;
import pro.sketchware.ai.providers.ProviderConnectionTester;
import pro.sketchware.ai.providers.ProviderMetadata;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.ai.security.LogRedactor;

/**
 * Optional external AntiGem IDE Bridge HTTP connector (localhost:1238/1236/1240/1234 or remote HTTPS).
 * Pairs cleanly with a user's running AntiGem bridge daemon when available without requiring
 * Termux/Go binaries inside Sketchware Pro.
 */
public final class AntigemBridgeAdapter implements ProviderAdapter {

    private final ProviderMetadata metadata = new ProviderMetadata(
            ProviderType.ANTIGEM_BRIDGE,
            "AntiGem Bridge",
            "Optional HTTP connector to running AntiGem bridge (ports 1238/1236/1240/1234 or remote HTTPS)",
            ProviderType.ANTIGEM_BRIDGE.getOfficialComplianceNote(),
            "12-char AntiGem CSRF Token or Local Loopback",
            Arrays.asList(ProviderAuthMethod.BEARER_TOKEN, ProviderAuthMethod.NONE),
            R.drawable.ic_ai_logo_bridge
    );

    @NonNull
    @Override
    public ProviderType getProviderType() {
        return ProviderType.ANTIGEM_BRIDGE;
    }

    @NonNull
    @Override
    public ProviderMetadata getMetadata() {
        return metadata;
    }

    @NonNull
    @Override
    public ProviderConnectionTester.ConnectionResult testConnection(@NonNull AiProviderConfig config,
                                                                    @Nullable String credential,
                                                                    @Nullable Map<String, String> customHeaders,
                                                                    @NonNull OkHttpClient httpClient) {
        long startNs = System.nanoTime();
        List<String> secrets = AiHttpHeaders.collectSecrets(credential, customHeaders);
        try {
            String probePath = config.getChatCompletionsPath().isEmpty()
                    ? "api/health" : config.getChatCompletionsPath();
            String url = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), probePath, config.isAllowLocalCleartext());

            OkHttpClient client = httpClient.newBuilder()
                    .connectTimeout(Math.min(10, config.getTimeoutSeconds()), TimeUnit.SECONDS)
                    .readTimeout(Math.min(15, config.getTimeoutSeconds()), TimeUnit.SECONDS)
                    .build();

            Request.Builder reqBuilder = new Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .get();
            BridgeHubClient.applyBridgeAuthHeaders(reqBuilder, credential);
            AiHttpHeaders.apply(reqBuilder, config, credential, customHeaders);

            try (Response resp = client.newCall(reqBuilder.build()).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.isSuccessful()) {
                    return new ProviderConnectionTester.ConnectionResult(
                            true, resp.code(), elapsedMs(startNs),
                            Collections.singletonList("antigem-bridge"),
                            "Connected to AntiGem Bridge (" + url + ")");
                }
                return new ProviderConnectionTester.ConnectionResult(
                        false, resp.code(), elapsedMs(startNs), Collections.emptyList(),
                        ErrorHandler.classifyHttpFailure(ProviderType.ANTIGEM_BRIDGE, resp.code(), body, secrets)
                                .formatDisplayMessage());
            }
        } catch (IllegalArgumentException | IOException e) {
            return new ProviderConnectionTester.ConnectionResult(false, 0, elapsedMs(startNs),
                    Collections.emptyList(),
                    "AntiGem Bridge unreachable: " + LogRedactor.redact(e.getMessage(), secrets));
        }
    }

    @NonNull
    @Override
    public List<ProviderModelInfo> listSupportedModels(@NonNull AiProviderConfig config,
                                                       @Nullable String credential,
                                                       @Nullable Map<String, String> customHeaders,
                                                       @NonNull OkHttpClient httpClient) {
        return Collections.singletonList(new ProviderModelInfo(
                "antigem-bridge", "AntiGem Bridge Status",
                ProviderType.ANTIGEM_BRIDGE, false, false, false, 0,
                "External bridge health/pairing check"
        ));
    }

    @Override
    public void executeChat(@NonNull AiProviderConfig config,
                            @Nullable String credential,
                            @Nullable Map<String, String> customHeaders,
                            @NonNull AiChatRequest request,
                            @NonNull AiChatHandle handle,
                            @NonNull OkHttpClient httpClient,
                            @NonNull AiChatListener listener) {
        String path = config.getChatCompletionsPath() != null ? config.getChatCompletionsPath().toLowerCase() : "";
        if (path.contains("chat/completions")) {
            new OpenAiProviderAdapter(ProviderType.CUSTOM_COMPATIBLE)
                    .executeChat(config, credential, customHeaders, request, handle, httpClient, listener);
            return;
        }
        AiProviderError err = ErrorHandler.policyLimitation(
                ProviderType.ANTIGEM_BRIDGE,
                "AntiGem Bridge pairs with external CLI tools (AGY/Claude/Codex auth & status) and does not expose an in-app chat completion endpoint directly.",
                "Select Gemini, Claude, OpenAI, or DeepSeek (with an API key or OpenAI-compatible URL) as your active Chat provider in Accounts."
        );
        try {
            listener.onStarted();
            listener.onError(err.formatDisplayMessage(), 400);
        } finally {
            handle.markCompleted();
        }
    }

    private static long elapsedMs(long startNs) {
        return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs));
    }
}
