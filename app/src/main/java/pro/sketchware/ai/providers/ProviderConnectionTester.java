package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.ai.security.LogRedactor;

/**
 * Tests OpenAI-compatible and Custom URL endpoints using standard HTTPS certificate validation
 * and discovers available models when the server exposes a models endpoint.
 */
public final class ProviderConnectionTester {

    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");
    private static final OkHttpClient BASE_CLIENT = new OkHttpClient();

    public static final class ConnectionResult {
        private final boolean success;
        private final int httpCode;
        private final long latencyMs;
        private final List<String> discoveredModels;
        private final String message;

        public ConnectionResult(boolean success, int httpCode, long latencyMs,
                                List<String> discoveredModels, String message) {
            this.success = success;
            this.httpCode = httpCode;
            this.latencyMs = latencyMs;
            this.discoveredModels = discoveredModels != null
                    ? Collections.unmodifiableList(new ArrayList<>(discoveredModels))
                    : Collections.emptyList();
            this.message = message;
        }

        public boolean isSuccess() {
            return success;
        }

        public int getHttpCode() {
            return httpCode;
        }

        public long getLatencyMs() {
            return latencyMs;
        }

        public List<String> getDiscoveredModels() {
            return discoveredModels;
        }

        public String getMessage() {
            return message;
        }
    }

    public ConnectionResult testConnection(@NonNull AiProviderConfig config,
                                           @Nullable String apiKey,
                                           @Nullable Map<String, String> customHeaders) {
        long startNs = System.nanoTime();
        List<String> secretsToRedact = collectSecrets(apiKey, customHeaders);
        try {
            AiProviderRepository.validateProvider(config, customHeaders);
            if (config.getAuthType().requiresSecret() && (apiKey == null || apiKey.trim().isEmpty())) {
                return new ConnectionResult(false, 0, elapsedMs(startNs), Collections.emptyList(),
                        "Authentication requires an API key / token");
            }

            OkHttpClient client = BASE_CLIENT.newBuilder()
                    .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .writeTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .build();

            List<String> models = Collections.emptyList();
            if (!config.getModelsPath().isEmpty()) {
                String modelsUrl = EndpointValidator.resolveEndpointUrl(
                        config.getBaseUrl(), config.getModelsPath(), config.isAllowLocalCleartext());
                Request modelsReq = applyHeaders(new Request.Builder().url(modelsUrl).get(),
                        config, apiKey, customHeaders).build();

                try (Response resp = client.newCall(modelsReq).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (resp.isSuccessful()) {
                        models = parseModelIds(body);
                        String summary = models.isEmpty()
                                ? "Connected (HTTP " + resp.code() + ")"
                                : "Connected (" + models.size() + " model(s) discovered)";
                        return new ConnectionResult(true, resp.code(), elapsedMs(startNs), models, summary);
                    }
                    if (resp.code() == 401 || resp.code() == 403) {
                        return new ConnectionResult(false, resp.code(), elapsedMs(startNs), Collections.emptyList(),
                                "Authentication rejected (HTTP " + resp.code() + "): "
                                        + extractErrorSummary(body, secretsToRedact));
                    }
                    // If /models is unsupported (404/405), fall through to probe chat completion endpoint.
                    if (resp.code() != 404 && resp.code() != 405 && resp.code() != 501) {
                        return new ConnectionResult(false, resp.code(), elapsedMs(startNs), Collections.emptyList(),
                                "Endpoint error (HTTP " + resp.code() + "): "
                                        + extractErrorSummary(body, secretsToRedact));
                    }
                }
            }

            String chatUrl = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), config.getChatCompletionsPath(), config.isAllowLocalCleartext());
            String probeModel = config.getModelId().isEmpty() ? "gpt-4o-mini" : config.getModelId();
            JsonObject payload = new JsonObject();
            payload.addProperty("model", probeModel);
            payload.addProperty("max_tokens", 1);
            payload.addProperty("stream", false);
            JsonArray messages = new JsonArray();
            JsonObject ping = new JsonObject();
            ping.addProperty("role", "user");
            ping.addProperty("content", "ping");
            messages.add(ping);
            payload.add("messages", messages);

            Request chatReq = applyHeaders(
                    new Request.Builder().url(chatUrl).post(RequestBody.create(payload.toString(), JSON_MEDIA_TYPE)),
                    config, apiKey, customHeaders
            ).build();

            try (Response resp = client.newCall(chatReq).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.isSuccessful()) {
                    return new ConnectionResult(true, resp.code(), elapsedMs(startNs), models,
                            "Connected to chat endpoint (HTTP " + resp.code() + ")");
                }
                return new ConnectionResult(false, resp.code(), elapsedMs(startNs), models,
                        "Chat endpoint error (HTTP " + resp.code() + "): "
                                + extractErrorSummary(body, secretsToRedact));
            }
        } catch (IllegalArgumentException | IOException e) {
            return new ConnectionResult(false, 0, elapsedMs(startNs), Collections.emptyList(),
                    LogRedactor.redact(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(),
                            secretsToRedact));
        }
    }

    static Request.Builder applyHeaders(Request.Builder builder,
                                        AiProviderConfig config,
                                        @Nullable String apiKey,
                                        @Nullable Map<String, String> customHeaders) {
        builder.header("Accept", "application/json");
        AuthType authType = config.getAuthType();
        if (authType != AuthType.NONE && apiKey != null && !apiKey.trim().isEmpty()) {
            String headerName = config.getAuthHeaderName().isEmpty()
                    ? authType.getDefaultHeaderName()
                    : config.getAuthHeaderName();
            String value = authType.getValuePrefix() + apiKey.trim();
            builder.header(headerName, value);
        }
        if (customHeaders != null) {
            for (Map.Entry<String, String> entry : customHeaders.entrySet()) {
                builder.header(entry.getKey(), entry.getValue());
            }
        }
        return builder;
    }

    public static List<String> parseModelIds(String jsonBody) {
        if (jsonBody == null || jsonBody.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            JsonElement root = JsonParser.parseString(jsonBody);
            if (!root.isJsonObject()) {
                return Collections.emptyList();
            }
            JsonObject obj = root.getAsJsonObject();
            JsonArray arr = obj.has("data") && obj.get("data").isJsonArray()
                    ? obj.getAsJsonArray("data")
                    : (obj.has("models") && obj.get("models").isJsonArray() ? obj.getAsJsonArray("models") : null);
            if (arr == null) {
                return Collections.emptyList();
            }
            List<String> ids = new ArrayList<>();
            for (JsonElement el : arr) {
                if (el.isJsonObject()) {
                    JsonObject item = el.getAsJsonObject();
                    if (item.has("id") && item.get("id").isJsonPrimitive()) {
                        String id = item.get("id").getAsString().trim();
                        if (!id.isEmpty()) ids.add(id);
                    } else if (item.has("name") && item.get("name").isJsonPrimitive()) {
                        String name = item.get("name").getAsString().trim();
                        if (!name.isEmpty()) ids.add(name);
                    }
                } else if (el.isJsonPrimitive()) {
                    String id = el.getAsString().trim();
                    if (!id.isEmpty()) ids.add(id);
                }
            }
            return ids;
        } catch (RuntimeException e) {
            return Collections.emptyList();
        }
    }

    private static String extractErrorSummary(String body, List<String> secretsToRedact) {
        if (body == null || body.trim().isEmpty()) {
            return "Empty response";
        }
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (parsed.isJsonObject()) {
                JsonObject obj = parsed.getAsJsonObject();
                if (obj.has("error")) {
                    JsonElement err = obj.get("error");
                    if (err.isJsonObject() && err.getAsJsonObject().has("message")) {
                        return LogRedactor.redact(err.getAsJsonObject().get("message").getAsString(), secretsToRedact);
                    }
                    if (err.isJsonPrimitive()) {
                        return LogRedactor.redact(err.getAsString(), secretsToRedact);
                    }
                }
                if (obj.has("message") && obj.get("message").isJsonPrimitive()) {
                    return LogRedactor.redact(obj.get("message").getAsString(), secretsToRedact);
                }
            }
        } catch (RuntimeException ignored) {
        }
        String singleLine = body.replace('\n', ' ').replace('\r', ' ').trim();
        if (singleLine.length() > 180) {
            singleLine = singleLine.substring(0, 180) + "...";
        }
        return LogRedactor.redact(singleLine, secretsToRedact);
    }

    private static List<String> collectSecrets(@Nullable String apiKey, @Nullable Map<String, String> customHeaders) {
        List<String> secrets = new ArrayList<>();
        if (apiKey != null && !apiKey.isEmpty()) {
            secrets.add(apiKey);
        }
        if (customHeaders != null) {
            secrets.addAll(customHeaders.values());
        }
        return secrets;
    }

    private static long elapsedMs(long startNs) {
        return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs));
    }
}
