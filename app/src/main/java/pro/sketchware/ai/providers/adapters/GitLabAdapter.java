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
import java.util.regex.Pattern;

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
 * Official GitLab REST API v4 account integration adapter (inspired by AntiGem GitLabManager).
 * Supports gitlab.com and custom HTTPS GitLab hosts via OAuth 2.0 PKCE or Personal Access Token.
 */
public final class GitLabAdapter implements ProviderAdapter {

    private static final Pattern HOST_PATTERN = Pattern.compile(
            "^[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?(?::[0-9]{1,5})?$");

    private final ProviderMetadata metadata = new ProviderMetadata(
            ProviderType.GITLAB,
            "GitLab Account",
            "GitLab.com or self-hosted GitLab (OAuth PKCE / PAT)",
            ProviderType.GITLAB.getOfficialComplianceNote(),
            "GitLab OAuth 2.0 PKCE or PAT",
            Arrays.asList(ProviderAuthMethod.OAUTH2_PKCE, ProviderAuthMethod.BEARER_TOKEN, ProviderAuthMethod.API_KEY),
            R.drawable.ic_ai_logo_gitlab
    );

    @Nullable
    public static String normalizeHost(@Nullable String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim().toLowerCase(Locale.ROOT);
        if (cleaned.startsWith("https://")) cleaned = cleaned.substring(8);
        else if (cleaned.startsWith("http://")) cleaned = cleaned.substring(7);
        int slash = cleaned.indexOf('/');
        if (slash >= 0) cleaned = cleaned.substring(0, slash);
        while (cleaned.endsWith(".")) cleaned = cleaned.substring(0, cleaned.length() - 1);
        if (cleaned.isEmpty() || cleaned.length() > 253 || cleaned.contains("..")) return null;
        return HOST_PATTERN.matcher(cleaned).matches() ? cleaned : null;
    }

    @NonNull
    @Override
    public ProviderType getProviderType() {
        return ProviderType.GITLAB;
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
            if (credential == null || credential.trim().isEmpty()) {
                return new ProviderConnectionTester.ConnectionResult(false, 401, elapsedMs(startNs),
                        Collections.emptyList(), "GitLab OAuth token or Personal Access Token is required");
            }
            String userUrl = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl().isEmpty() ? "https://gitlab.com" : config.getBaseUrl(),
                    "api/v4/user", config.isAllowLocalCleartext());

            OkHttpClient client = httpClient.newBuilder()
                    .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .writeTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .build();

            Request.Builder reqBuilder = new Request.Builder()
                    .url(userUrl)
                    .header("Accept", "application/json")
                    .header("User-Agent", "Sketchware-Pro-AI-Studio")
                    .get();
            AiHttpHeaders.apply(reqBuilder, config.getAuthType(),
                    config.getAuthHeaderName().isEmpty() ? "Authorization" : config.getAuthHeaderName(),
                    credential, customHeaders);

            try (Response resp = client.newCall(reqBuilder.build()).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.isSuccessful()) {
                    String username = extractUsername(body);
                    return new ProviderConnectionTester.ConnectionResult(
                            true,
                            resp.code(),
                            elapsedMs(startNs),
                            Collections.emptyList(),
                            "Verified GitLab account (@" + (username.isEmpty() ? "gitlab-user" : username)
                                    + ") on " + config.getBaseUrl()
                    );
                }
                return new ProviderConnectionTester.ConnectionResult(
                        false, resp.code(), elapsedMs(startNs), Collections.emptyList(),
                        ErrorHandler.classifyHttpFailure(ProviderType.GITLAB, resp.code(), body, secrets)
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
        AiProviderError err = ErrorHandler.policyLimitation(
                ProviderType.GITLAB,
                "GitLab account connection authenticates your GitLab identity & repositories cleanly; "
                        + "select an AI model provider (Claude, Gemini, OpenAI, OpenRouter, etc.) for chat generation.",
                "Switch active provider in AI Chat or test GitLab identity in AI Accounts."
        );
        try {
            listener.onStarted();
            listener.onError(err.formatDisplayMessage(), 400);
        } finally {
            handle.markCompleted();
        }
    }

    private static String extractUsername(String body) {
        if (body == null || body.trim().isEmpty()) return "";
        try {
            JsonElement el = JsonParser.parseString(body);
            if (el.isJsonObject()) {
                JsonObject obj = el.getAsJsonObject();
                if (obj.has("username") && obj.get("username").isJsonPrimitive()) {
                    return obj.get("username").getAsString();
                }
            }
        } catch (RuntimeException ignored) {
        }
        return "";
    }

    private static long elapsedMs(long startNs) {
        return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs));
    }
}
