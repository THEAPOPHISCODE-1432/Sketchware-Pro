package pro.sketchware.ai.providers.adapters;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import pro.sketchware.R;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiProviderError;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.network.AiHttpHeaders;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.providers.ErrorHandler;
import pro.sketchware.ai.providers.ProviderAdapter;
import pro.sketchware.ai.providers.ProviderConnectionTester;
import pro.sketchware.ai.providers.ProviderMetadata;
import pro.sketchware.ai.providers.StreamingManager;
import pro.sketchware.ai.security.EndpointValidator;

/**
 * Official Google Antigravity integration adapter via Gemini Interactions API (/v1beta/interactions).
 * Authenticates solely through Gemini Developer API Key (x-goog-api-key) or Google OAuth 2.0 PKCE.
 * Never reverse-engineers private desktop IDE OAuth callbacks or browser cookies.
 */
public final class GoogleAntigravityAdapter implements ProviderAdapter {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final ProviderMetadata metadata = new ProviderMetadata(
            ProviderType.GOOGLE_ANTIGRAVITY,
            "Google Antigravity",
            "Gemini Interactions API (antigravity-preview) via API Key or Google PKCE",
            ProviderType.GOOGLE_ANTIGRAVITY.getOfficialComplianceNote(),
            "Gemini API Key or Google OAuth 2.0 PKCE",
            Arrays.asList(ProviderAuthMethod.API_KEY, ProviderAuthMethod.OAUTH2_PKCE),
            R.drawable.ic_ai_logo_antigravity
    );

    private final GoogleGeminiAdapter geminiDelegate = new GoogleGeminiAdapter();

    @NonNull
    @Override
    public ProviderType getProviderType() {
        return ProviderType.GOOGLE_ANTIGRAVITY;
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
        ProviderConnectionTester.ConnectionResult res =
                geminiDelegate.testConnection(config, credential, customHeaders, httpClient);
        if (res.isSuccess()) {
            List<String> combined = new java.util.ArrayList<>();
            combined.add("antigravity-preview-09-2026");
            for (String m : res.getDiscoveredModels()) {
                if (!combined.contains(m)) combined.add(m);
            }
            return new ProviderConnectionTester.ConnectionResult(
                    true, res.getHttpCode(), res.getLatencyMs(), combined,
                    "Connected to Google Antigravity Interactions host (" + combined.size() + " model/agent ids)");
        }
        return res;
    }

    @NonNull
    @Override
    public List<ProviderModelInfo> listSupportedModels(@NonNull AiProviderConfig config,
                                                       @Nullable String credential,
                                                       @Nullable Map<String, String> customHeaders,
                                                       @NonNull OkHttpClient httpClient) {
        return geminiDelegate.listSupportedModels(config, credential, customHeaders, httpClient);
    }

    @Override
    public void executeChat(@NonNull AiProviderConfig config,
                            @Nullable String credential,
                            @Nullable Map<String, String> customHeaders,
                            @NonNull AiChatRequest request,
                            @NonNull AiChatHandle handle,
                            @NonNull OkHttpClient httpClient,
                            @NonNull AiChatListener listener) {
        String modelId = request.getModelOverride() != null && !request.getModelOverride().trim().isEmpty()
                ? request.getModelOverride().trim()
                : config.getModelId().trim();
        String path = config.getChatCompletionsPath();
        boolean useInteractions = path.contains("interactions") || modelId.startsWith("antigravity");
        if (!useInteractions) {
            geminiDelegate.executeChat(config, credential, customHeaders, request, handle, httpClient, listener);
            return;
        }

        List<String> secrets = AiHttpHeaders.collectSecrets(credential, customHeaders);
        StringBuilder contentAcc = new StringBuilder();
        try {
            AiProviderRepository.validateProvider(config, customHeaders);
            if (credential == null || credential.trim().isEmpty()) {
                listener.onError(ErrorHandler.configurationError(
                        ProviderType.GOOGLE_ANTIGRAVITY,
                        "Gemini API key or Google OAuth PKCE token is missing").formatDisplayMessage(), 401);
                return;
            }
            if (modelId.isEmpty()) {
                listener.onError(ErrorHandler.unsupportedModel(
                        ProviderType.GOOGLE_ANTIGRAVITY, "", "No Antigravity agent/model selected").formatDisplayMessage(), 400);
                return;
            }

            boolean stream = request.getStreamOverride() != null
                    ? request.getStreamOverride()
                    : config.isStreamingEnabled();
            String effectivePath = path.isEmpty() ? "v1beta/interactions" : path;
            String url = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), effectivePath, config.isAllowLocalCleartext());

            JsonObject payload = buildInteractionsPayload(request, modelId, stream);

            Request.Builder reqBuilder = GoogleGeminiAdapter.applyGoogleAuth(
                    new Request.Builder().url(url)
                            .header("Accept", stream ? "text/event-stream, application/json" : "application/json")
                            .post(RequestBody.create(payload.toString(), JSON_MEDIA)),
                    config, credential, customHeaders);

            OkHttpClient client = httpClient.newBuilder()
                    .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .writeTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .build();

            Call call = client.newCall(reqBuilder.build());
            handle.attachCall(call);
            listener.onStarted();

            try (Response response = call.execute()) {
                ResponseBody body = response.body();
                if (!response.isSuccessful()) {
                    String errBody = body != null ? body.string() : "";
                    AiProviderError err = ErrorHandler.classifyHttpFailure(
                            ProviderType.GOOGLE_ANTIGRAVITY, response.code(), errBody, secrets);
                    listener.onError(err.formatDisplayMessage(), response.code());
                    return;
                }
                if (body == null) {
                    listener.onError("Antigravity Interactions API returned an empty body", response.code());
                    return;
                }
                String ct = response.header("Content-Type", "");
                boolean isSse = stream && ct != null && ct.toLowerCase().contains("text/event-stream");
                if (isSse) {
                    streamInteractionsSse(body, handle, modelId, contentAcc, secrets, listener);
                } else {
                    parseInteractionsJson(body.string(), modelId, secrets, listener);
                }
            }
        } catch (IOException | RuntimeException e) {
            if (handle.isCancelled()) {
                listener.onCancelled(contentAcc.toString());
            } else {
                AiProviderError err = ErrorHandler.classifyException(
                        ProviderType.GOOGLE_ANTIGRAVITY, e, false, contentAcc.length() > 0, secrets);
                listener.onError(err.formatDisplayMessage(), err.getHttpCode());
            }
        } finally {
            handle.markCompleted();
        }
    }

    private void streamInteractionsSse(ResponseBody body,
                                       AiChatHandle handle,
                                       String modelId,
                                       StringBuilder contentAcc,
                                       List<String> secrets,
                                       AiChatListener listener) throws IOException {
        int[] usage = new int[3];
        String[] failedMsg = {null};
        boolean[] completedFlag = {false};

        boolean terminal = StreamingManager.readSseStream(body, handle, (eventName, payload) -> {
            if ("[DONE]".equals(payload)) {
                completedFlag[0] = true;
                return true;
            }
            try {
                JsonElement el = JsonParser.parseString(payload);
                if (!el.isJsonObject()) return false;
                JsonObject obj = el.getAsJsonObject();
                String eventType = getString(obj, "event_type").isEmpty() ? eventName : getString(obj, "event_type");

                if (obj.has("delta") && obj.get("delta").isJsonObject()) {
                    String deltaText = extractTextFromStepOrDelta(obj.getAsJsonObject("delta"));
                    if (!deltaText.isEmpty()) {
                        contentAcc.append(deltaText);
                        listener.onDelta(deltaText);
                    }
                } else if (obj.has("text") && obj.get("text").isJsonPrimitive()) {
                    String txt = obj.get("text").getAsString();
                    if (!txt.isEmpty()) {
                        contentAcc.append(txt);
                        listener.onDelta(txt);
                    }
                }

                if (obj.has("interaction") && obj.get("interaction").isJsonObject()) {
                    JsonObject interaction = obj.getAsJsonObject("interaction");
                    readInteractionUsage(interaction, usage);
                    String status = getString(interaction, "status");
                    if ("completed".equals(status) || "requires_action".equals(status)) {
                        completedFlag[0] = true;
                        if (contentAcc.length() == 0) {
                            String fallback = extractInteractionStepsText(interaction);
                            if (!fallback.isEmpty()) {
                                contentAcc.append(fallback);
                                listener.onDelta(fallback);
                            }
                        }
                    } else if ("failed".equals(status)) {
                        failedMsg[0] = AiHttpHeaders.extractErrorSummary(payload, secrets);
                        return true;
                    } else if ("cancelled".equals(status)) {
                        handle.cancel();
                        return true;
                    }
                }
                return "interaction.completed".equals(eventType);
            } catch (RuntimeException ignored) {
                return false;
            }
        });

        if (handle.isCancelled()) {
            listener.onCancelled(contentAcc.toString());
            return;
        }
        if (failedMsg[0] != null) {
            listener.onError(failedMsg[0], 0);
            return;
        }
        if (!terminal && !completedFlag[0]) {
            listener.onError(new AiProviderError(
                    AiProviderError.ErrorCategory.STREAM_INTERRUPTED,
                    0, true, false,
                    "Antigravity stream terminated unexpectedly",
                    "Retry request.",
                    ProviderType.GOOGLE_ANTIGRAVITY
            ).formatDisplayMessage(), 0);
            return;
        }

        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, contentAcc.toString())
                .modelId(modelId)
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(usage[0], usage[1], usage[2]));
    }

    private void parseInteractionsJson(String raw,
                                       String modelId,
                                       List<String> secrets,
                                       AiChatListener listener) {
        try {
            JsonElement el = JsonParser.parseString(raw);
            if (!el.isJsonObject()) {
                listener.onError("Unexpected non-JSON Antigravity response", 0);
                return;
            }
            JsonObject obj = el.getAsJsonObject();
            JsonObject interaction = obj.has("interaction") && obj.get("interaction").isJsonObject()
                    ? obj.getAsJsonObject("interaction")
                    : obj;
            String status = getString(interaction, "status");
            if ("failed".equals(status)) {
                listener.onError("Antigravity interaction failed: "
                        + AiHttpHeaders.extractErrorSummary(raw, secrets), 0);
                return;
            }
            String text = extractInteractionStepsText(interaction);
            int[] usage = new int[3];
            readInteractionUsage(interaction, usage);
            if (!text.isEmpty()) {
                listener.onDelta(text);
            }
            ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, text)
                    .modelId(modelId)
                    .status(ChatMessage.Status.COMPLETE)
                    .build();
            listener.onComplete(assistant, new AiChatListener.UsageInfo(usage[0], usage[1], usage[2]));
        } catch (RuntimeException e) {
            listener.onError(ErrorHandler.classifyException(
                    ProviderType.GOOGLE_ANTIGRAVITY, e, false, false, secrets).formatDisplayMessage(), 0);
        }
    }

    public static JsonObject buildInteractionsPayload(@NonNull AiChatRequest request,
                                                      @NonNull String modelId,
                                                      boolean stream) {
        JsonObject root = new JsonObject();
        if (modelId.startsWith("antigravity")) {
            root.addProperty("agent", modelId);
        } else {
            root.addProperty("model", modelId);
        }
        StringBuilder inputBuf = new StringBuilder();
        for (ChatMessage msg : request.getMessages()) {
            if (inputBuf.length() > 0) inputBuf.append("\n\n");
            inputBuf.append(msg.getRole().getApiRole().toUpperCase(java.util.Locale.ROOT))
                    .append(": ")
                    .append(msg.getContent());
        }
        root.addProperty("input", inputBuf.toString());
        root.addProperty("stream", stream);
        return root;
    }

    private static String extractInteractionStepsText(JsonObject interaction) {
        StringBuilder out = new StringBuilder();
        if (interaction.has("steps") && interaction.get("steps").isJsonArray()) {
            appendArrayTexts(interaction.getAsJsonArray("steps"), out);
        } else if (interaction.has("outputs") && interaction.get("outputs").isJsonArray()) {
            appendArrayTexts(interaction.getAsJsonArray("outputs"), out);
        }
        return out.toString();
    }

    private static void appendArrayTexts(JsonArray arr, StringBuilder out) {
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            String txt = extractTextFromStepOrDelta(el.getAsJsonObject());
            if (!txt.isEmpty()) {
                out.append(txt);
            }
        }
    }

    private static String extractTextFromStepOrDelta(JsonObject obj) {
        if (obj.has("text") && obj.get("text").isJsonPrimitive()) {
            return obj.get("text").getAsString();
        }
        if (obj.has("content") && obj.get("content").isJsonObject()) {
            JsonObject c = obj.getAsJsonObject("content");
            if (c.has("text") && c.get("text").isJsonPrimitive()) {
                return c.get("text").getAsString();
            }
        }
        return "";
    }

    private static void readInteractionUsage(JsonObject interaction, int[] usage) {
        if (!interaction.has("usage") || !interaction.get("usage").isJsonObject()) return;
        JsonObject u = interaction.getAsJsonObject("usage");
        usage[0] = getInt(u, "total_input_tokens", usage[0]);
        usage[1] = getInt(u, "total_output_tokens", usage[1]);
        usage[2] = getInt(u, "total_tokens", usage[0] + usage[1]);
    }

    private static String getString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return "";
        return obj.get(key).getAsString();
    }

    private static int getInt(JsonObject obj, String key, int defVal) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return defVal;
        try {
            return obj.get(key).getAsInt();
        } catch (RuntimeException e) {
            return defVal;
        }
    }
}
