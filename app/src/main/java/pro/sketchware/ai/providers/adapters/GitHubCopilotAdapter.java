package pro.sketchware.ai.providers.adapters;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import pro.sketchware.R;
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
 * Official GitHub OAuth 2.0 Device Flow & compatible inference adapter.
 * Connects verified GitHub accounts via https://api.github.com/user while refusing unofficial
 * VS Code internal Copilot header/session spoofing (copilot_internal).
 */
public final class GitHubCopilotAdapter implements ProviderAdapter {

    private final ProviderMetadata metadata = new ProviderMetadata(
            ProviderType.GITHUB_COPILOT,
            "GitHub / Copilot",
            "Official GitHub OAuth Device Flow + verified GitHub identity",
            ProviderType.GITHUB_COPILOT.getOfficialComplianceNote(),
            "GitHub OAuth Device Flow or PAT",
            Arrays.asList(ProviderAuthMethod.GITHUB_DEVICE_FLOW, ProviderAuthMethod.BEARER_TOKEN),
            R.drawable.ic_ai_logo_github_copilot
    );

    @NonNull
    @Override
    public ProviderType getProviderType() {
        return ProviderType.GITHUB_COPILOT;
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
        if (isDisallowedPrivateCopilotUrl(config)) {
            return new ProviderConnectionTester.ConnectionResult(false, 403, 0,
                    Collections.emptyList(),
                    "Private/internal Copilot endpoints (copilot_internal / api.githubcopilot.com) are disallowed. Use official GitHub Device Flow or Azure AI Foundry.");
        }
        if (hasOfficialInferenceEndpoint(config)) {
            return new OpenAiProviderAdapter(ProviderType.GITHUB_COPILOT)
                    .testConnection(config, credential, customHeaders, httpClient);
        }

        long startNs = System.nanoTime();
        List<String> secrets = AiHttpHeaders.collectSecrets(credential, customHeaders);
        try {
            if (credential == null || credential.trim().isEmpty()) {
                return new ProviderConnectionTester.ConnectionResult(false, 401, elapsedMs(startNs),
                        Collections.emptyList(), "GitHub OAuth Device Flow token or PAT is required");
            }
            String userUrl = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl().isEmpty() ? "https://api.github.com" : config.getBaseUrl(),
                    "user", config.isAllowLocalCleartext());

            OkHttpClient client = httpClient.newBuilder()
                    .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .writeTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .build();

            Request.Builder reqBuilder = new Request.Builder()
                    .url(userUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "Sketchware-Pro-AI-Studio")
                    .get();
            AiHttpHeaders.apply(reqBuilder, config.getAuthType(), "Authorization", credential, customHeaders);

            try (Response resp = client.newCall(reqBuilder.build()).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.isSuccessful()) {
                    String login = extractLogin(body);
                    return new ProviderConnectionTester.ConnectionResult(
                            true,
                            resp.code(),
                            elapsedMs(startNs),
                            Collections.emptyList(),
                            "Verified GitHub account (@" + (login.isEmpty() ? "github-user" : login)
                                    + "). Add an official inference endpoint (e.g. Azure AI Foundry) for chat calls."
                    );
                }
                return new ProviderConnectionTester.ConnectionResult(
                        false, resp.code(), elapsedMs(startNs), Collections.emptyList(),
                        ErrorHandler.classifyHttpFailure(ProviderType.GITHUB_COPILOT, resp.code(), body, secrets)
                                .formatDisplayMessage());
            }
        } catch (IllegalArgumentException | IOException e) {
            return new ProviderConnectionTester.ConnectionResult(false, 0, elapsedMs(startNs),
                    Collections.emptyList(), LogRedactor.redact(e.getMessage(), secrets));
        }
    }

    @NonNull
    @Override
    public List<ProviderModelInfo> listSupportedModels(@NonNull AiProviderConfig config,
                                                       @Nullable String credential,
                                                       @Nullable Map<String, String> customHeaders,
                                                       @NonNull OkHttpClient httpClient) {
        if (hasOfficialInferenceEndpoint(config)) {
            return new OpenAiProviderAdapter(ProviderType.GITHUB_COPILOT)
                    .listSupportedModels(config, credential, customHeaders, httpClient);
        }
        return Collections.emptyList();
    }

    @Override
    public void executeChat(@NonNull AiProviderConfig config,
                            @Nullable String credential,
                            @Nullable Map<String, String> customHeaders,
                            @NonNull AiChatRequest request,
                            @NonNull AiChatHandle handle,
                            @NonNull OkHttpClient httpClient,
                            @NonNull AiChatListener listener) {
        if (isDisallowedPrivateCopilotUrl(config)) {
            try {
                listener.onStarted();
                listener.onError(ErrorHandler.policyLimitation(
                        ProviderType.GITHUB_COPILOT,
                        "Private VS Code Copilot internal endpoints are disallowed.",
                        "Use an official Azure AI Foundry / compatible HTTPS URL or switch providers."
                ).formatDisplayMessage(), 403);
            } finally {
                handle.markCompleted();
            }
            return;
        }
        if (hasOfficialInferenceEndpoint(config)) {
            new OpenAiProviderAdapter(ProviderType.GITHUB_COPILOT)
                    .executeChat(config, credential, customHeaders, request, handle, httpClient, listener);
            return;
        }

        AiProviderError policyErr = ErrorHandler.policyLimitation(
                ProviderType.GITHUB_COPILOT,
                "GitHub Copilot consumer subscriptions do not provide an official public third-party chat REST API, "
                        + "and internal VS Code endpoints are not used cleanly.",
                "Connect an official Azure AI Foundry / compatible HTTPS URL in Edit Provider, or switch to OpenAI/Claude/Gemini/Antigravity."
        );
        try {
            listener.onStarted();
            listener.onError(policyErr.formatDisplayMessage(), 403);
        } finally {
            handle.markCompleted();
        }
    }

    public static boolean isDisallowedPrivateCopilotUrl(@NonNull AiProviderConfig config) {
        String lowerBase = config.getBaseUrl().toLowerCase(Locale.ROOT);
        String lowerPath = config.getChatCompletionsPath().toLowerCase(Locale.ROOT);
        return lowerBase.contains("copilot_internal")
                || lowerBase.contains("githubcopilot.com")
                || lowerPath.contains("copilot_internal");
    }

    public static boolean hasOfficialInferenceEndpoint(@NonNull AiProviderConfig config) {
        if (isDisallowedPrivateCopilotUrl(config)) {
            return false;
        }
        String lowerBase = config.getBaseUrl().toLowerCase(Locale.ROOT);
        return !lowerBase.contains("api.github.com") && !config.getChatCompletionsPath().trim().isEmpty();
    }

    private static String extractLogin(String body) {
        if (body == null || body.trim().isEmpty()) return "";
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (!parsed.isJsonObject()) return "";
            JsonObject obj = parsed.getAsJsonObject();
            if (obj.has("login") && obj.get("login").isJsonPrimitive()) {
                return obj.get("login").getAsString();
            }
        } catch (RuntimeException ignored) {
        }
        return "";
    }

    private static long elapsedMs(long startNs) {
        return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs));
    }
}
