package pro.sketchware.ai.providers.adapters;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
import pro.sketchware.ai.model.AiToolDefinition;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.model.ReasoningEffort;
import pro.sketchware.ai.model.ToolCallRequest;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.network.AiHttpHeaders;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.providers.ErrorHandler;
import pro.sketchware.ai.providers.ModelCapabilityInspector;
import pro.sketchware.ai.providers.ProviderAdapter;
import pro.sketchware.ai.providers.ProviderConnectionTester;
import pro.sketchware.ai.providers.ProviderMetadata;
import pro.sketchware.ai.providers.StreamingManager;
import pro.sketchware.ai.security.EndpointValidator;

/**
 * Official OpenAI API and OpenAI-compatible HTTP endpoint adapter (/v1/chat/completions & /v1/models).
 * Keeps OpenAI API accounts explicitly separate from ChatGPT consumer Plus/Pro plans.
 */
public final class OpenAiProviderAdapter implements ProviderAdapter {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final ProviderType providerType;
    private final ProviderMetadata metadata;

    public OpenAiProviderAdapter(@NonNull ProviderType providerType) {
        this.providerType = providerType;
        if (providerType == ProviderType.OPENAI) {
            this.metadata = new ProviderMetadata(
                    ProviderType.OPENAI,
                    "OpenAI API",
                    "Official /v1/chat/completions & /v1/models (API billing only)",
                    ProviderType.OPENAI.getOfficialComplianceNote(),
                    "API Key / Bearer Token",
                    Arrays.asList(ProviderAuthMethod.API_KEY, ProviderAuthMethod.BEARER_TOKEN),
                    R.drawable.ic_ai_logo_openai
            );
        } else {
            this.metadata = new ProviderMetadata(
                    ProviderType.CUSTOM_COMPATIBLE,
                    "Custom / Compatible API",
                    "OpenRouter, Groq, DeepSeek, Azure AI Foundry, or localhost server",
                    ProviderType.CUSTOM_COMPATIBLE.getOfficialComplianceNote(),
                    "API Key, Bearer, Custom Header, or Local",
                    Arrays.asList(ProviderAuthMethod.API_KEY, ProviderAuthMethod.BEARER_TOKEN,
                            ProviderAuthMethod.CUSTOM_HEADER, ProviderAuthMethod.NONE),
                    R.drawable.ic_ai_logo_custom
            );
        }
    }

    @NonNull
    @Override
    public ProviderType getProviderType() {
        return providerType;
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
        return new ProviderConnectionTester().testConnection(config, credential, customHeaders);
    }

    @NonNull
    @Override
    public List<ProviderModelInfo> listSupportedModels(@NonNull AiProviderConfig config,
                                                       @Nullable String credential,
                                                       @Nullable Map<String, String> customHeaders,
                                                       @NonNull OkHttpClient httpClient) {
        if (!config.getModelsPath().isEmpty()) {
            try {
                AiProviderRepository.validateProvider(config, customHeaders);
                String modelsUrl = EndpointValidator.resolveEndpointUrl(
                        config.getBaseUrl(), config.getModelsPath(), config.isAllowLocalCleartext());
                Request req = AiHttpHeaders.apply(
                        new Request.Builder().url(modelsUrl).header("Accept", "application/json").get(),
                        config, credential, customHeaders).build();
                OkHttpClient client = httpClient.newBuilder()
                        .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                        .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (resp.isSuccessful()) {
                        List<ProviderModelInfo> inspected = ModelCapabilityInspector.inspectModels(body, providerType);
                        if (!inspected.isEmpty()) return inspected;
                    }
                }
            } catch (RuntimeException | IOException ignored) {
            }
        }
        ProviderConnectionTester.ConnectionResult probe =
                testConnection(config, credential, customHeaders, httpClient);
        if (!probe.isSuccess() || probe.getDiscoveredModels().isEmpty()) {
            return Collections.emptyList();
        }
        List<ProviderModelInfo> out = new ArrayList<>();
        for (String id : probe.getDiscoveredModels()) {
            out.add(new ProviderModelInfo(
                    id, id, providerType, true, true,
                    id.contains("4o") || id.contains("vision"),
                    128_000, "Discovered from server"
            ));
        }
        return out;
    }

    @Override
    public void executeChat(@NonNull AiProviderConfig config,
                            @Nullable String credential,
                            @Nullable Map<String, String> customHeaders,
                            @NonNull AiChatRequest request,
                            @NonNull AiChatHandle handle,
                            @NonNull OkHttpClient httpClient,
                            @NonNull AiChatListener listener) {
        List<String> secrets = AiHttpHeaders.collectSecrets(credential, customHeaders);
        StringBuilder contentAcc = new StringBuilder();
        try {
            AiProviderRepository.validateProvider(config, customHeaders);
            if (config.getAuthType().requiresSecret() && (credential == null || credential.trim().isEmpty())) {
                listener.onError(ErrorHandler.configurationError(providerType,
                        "Credentials missing for " + config.getName()).formatDisplayMessage(), 401);
                return;
            }
            String modelId = request.getModelOverride() != null && !request.getModelOverride().trim().isEmpty()
                    ? request.getModelOverride().trim()
                    : config.getModelId().trim();
            if (modelId.isEmpty()) {
                listener.onError(ErrorHandler.unsupportedModel(providerType, "", "Model ID is empty")
                        .formatDisplayMessage(), 400);
                return;
            }

            boolean stream = request.getStreamOverride() != null
                    ? request.getStreamOverride()
                    : config.isStreamingEnabled();
            double temperature = request.getTemperatureOverride() != null
                    ? request.getTemperatureOverride()
                    : config.getTemperature();
            int maxTokens = request.getMaxTokensOverride() != null
                    ? request.getMaxTokensOverride()
                    : config.getMaxTokens();

            String chatUrl = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), config.getChatCompletionsPath(), config.isAllowLocalCleartext());

            ReasoningEffort effort = request.getReasoningEffortOverride() != null
                    ? request.getReasoningEffortOverride()
                    : config.getReasoningEffort();
            JsonObject payload = buildChatPayload(request, modelId, temperature, maxTokens, stream, effort);
            Request.Builder reqBuilder = new Request.Builder()
                    .url(chatUrl)
                    .header("Accept", stream ? "text/event-stream, application/json" : "application/json")
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA));
            AiHttpHeaders.apply(reqBuilder, config, credential, customHeaders);

            OkHttpClient configuredClient = httpClient.newBuilder()
                    .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .writeTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .build();

            Call call = configuredClient.newCall(reqBuilder.build());
            handle.attachCall(call);
            listener.onStarted();

            try (Response response = call.execute()) {
                ResponseBody body = response.body();
                if (!response.isSuccessful()) {
                    String errBody = body != null ? body.string() : "";
                    AiProviderError err = ErrorHandler.classifyHttpFailure(
                            providerType, response.code(), errBody, secrets);
                    listener.onError(err.formatDisplayMessage(), response.code());
                    return;
                }
                if (body == null) {
                    listener.onError("Server returned empty response body", response.code());
                    return;
                }

                String contentType = response.header("Content-Type", "");
                boolean isSse = stream && contentType != null
                        && contentType.toLowerCase().contains("text/event-stream");
                if (isSse) {
                    streamSse(body, handle, modelId, contentAcc, listener);
                } else {
                    String raw = body.string();
                    if (handle.isCancelled()) {
                        listener.onCancelled(contentAcc.toString());
                        return;
                    }
                    if (stream && raw.startsWith("data:")) {
                        parseBufferedSse(raw, handle, modelId, contentAcc, listener);
                    } else {
                        parseJsonCompletion(raw, modelId, secrets, listener);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            boolean cancelled = handle.isCancelled();
            boolean partial = contentAcc.length() > 0;
            if (cancelled) {
                listener.onCancelled(contentAcc.toString());
            } else {
                AiProviderError err = ErrorHandler.classifyException(
                        providerType, e, false, partial, secrets);
                listener.onError(err.formatDisplayMessage(), err.getHttpCode());
            }
        } finally {
            handle.markCompleted();
        }
    }

    private void streamSse(ResponseBody body,
                           AiChatHandle handle,
                           String modelId,
                           StringBuilder contentAcc,
                           AiChatListener listener) throws IOException {
        Map<Integer, ToolAccumulator> toolAcc = new TreeMap<>();
        int[] usage = new int[3];
        boolean[] finishedCleanly = {false};

        boolean terminalSeen = StreamingManager.readSseStream(body, handle, (eventName, payload) -> {
            if ("[DONE]".equals(payload)) {
                finishedCleanly[0] = true;
                return true;
            }
            return applySseChunk(payload, contentAcc, toolAcc, usage, finishedCleanly, listener);
        });

        if (handle.isCancelled()) {
            listener.onCancelled(contentAcc.toString());
            return;
        }
        if (!terminalSeen && !finishedCleanly[0]) {
            listener.onError(new AiProviderError(
                    AiProviderError.ErrorCategory.STREAM_INTERRUPTED,
                    0, true, false,
                    "Streaming interrupted before terminal marker",
                    "Retry generation.",
                    providerType
            ).formatDisplayMessage(), 0);
            return;
        }

        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, contentAcc.toString())
                .modelId(modelId)
                .toolCalls(finalizeTools(toolAcc))
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(usage[0], usage[1], usage[2]));
    }

    private void parseBufferedSse(String raw,
                                AiChatHandle handle,
                                String modelId,
                                StringBuilder contentAcc,
                                AiChatListener listener) {
        Map<Integer, ToolAccumulator> toolAcc = new TreeMap<>();
        int[] usage = new int[3];
        boolean[] finishedCleanly = {false};

        boolean terminalSeen = StreamingManager.readBufferedSse(raw, handle, (eventName, payload) -> {
            if ("[DONE]".equals(payload)) {
                finishedCleanly[0] = true;
                return true;
            }
            return applySseChunk(payload, contentAcc, toolAcc, usage, finishedCleanly, listener);
        });

        if (handle.isCancelled()) {
            listener.onCancelled(contentAcc.toString());
            return;
        }
        if (!terminalSeen && !finishedCleanly[0] && contentAcc.length() == 0 && toolAcc.isEmpty()) {
            listener.onError("Malformed SSE response from provider", 0);
            return;
        }
        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, contentAcc.toString())
                .modelId(modelId)
                .toolCalls(finalizeTools(toolAcc))
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(usage[0], usage[1], usage[2]));
    }

    private static boolean applySseChunk(String payload,
                                         StringBuilder contentAcc,
                                         Map<Integer, ToolAccumulator> toolAcc,
                                         int[] usage,
                                         boolean[] finishedCleanly,
                                         AiChatListener listener) {
        try {
            JsonElement el = JsonParser.parseString(payload);
            if (!el.isJsonObject()) return false;
            JsonObject obj = el.getAsJsonObject();

            if (obj.has("usage") && obj.get("usage").isJsonObject()) {
                JsonObject u = obj.getAsJsonObject("usage");
                usage[0] = getInt(u, "prompt_tokens", usage[0]);
                usage[1] = getInt(u, "completion_tokens", usage[1]);
                usage[2] = getInt(u, "total_tokens", usage[2]);
            }

            if (obj.has("choices") && obj.get("choices").isJsonArray()) {
                JsonArray choices = obj.getAsJsonArray("choices");
                if (!choices.isEmpty() && choices.get(0).isJsonObject()) {
                    JsonObject choice = choices.get(0).getAsJsonObject();
                    if (choice.has("finish_reason") && choice.get("finish_reason").isJsonPrimitive()) {
                        String fr = choice.get("finish_reason").getAsString();
                        if (!fr.isEmpty() && !"null".equals(fr)) {
                            finishedCleanly[0] = true;
                        }
                    }
                    if (choice.has("delta") && choice.get("delta").isJsonObject()) {
                        JsonObject delta = choice.getAsJsonObject("delta");
                        if (delta.has("content") && delta.get("content").isJsonPrimitive()) {
                            String chunk = delta.get("content").getAsString();
                            if (!chunk.isEmpty()) {
                                contentAcc.append(chunk);
                                listener.onDelta(chunk);
                            }
                        }
                        if (delta.has("tool_calls") && delta.get("tool_calls").isJsonArray()) {
                            for (JsonElement tcEl : delta.getAsJsonArray("tool_calls")) {
                                if (!tcEl.isJsonObject()) continue;
                                JsonObject tc = tcEl.getAsJsonObject();
                                int idx = getInt(tc, "index", 0);
                                ToolAccumulator acc = toolAcc.computeIfAbsent(idx, k -> new ToolAccumulator());
                                if (tc.has("id") && tc.get("id").isJsonPrimitive()) {
                                    acc.id = tc.get("id").getAsString();
                                }
                                if (tc.has("function") && tc.get("function").isJsonObject()) {
                                    JsonObject fn = tc.getAsJsonObject("function");
                                    if (fn.has("name") && fn.get("name").isJsonPrimitive()) {
                                        acc.name = fn.get("name").getAsString();
                                    }
                                    if (fn.has("arguments") && fn.get("arguments").isJsonPrimitive()) {
                                        acc.args.append(fn.get("arguments").getAsString());
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    private void parseJsonCompletion(String raw,
                                     String modelId,
                                     List<String> secrets,
                                     AiChatListener listener) {
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                listener.onError("Unexpected non-JSON completion payload", 0);
                return;
            }
            JsonObject obj = parsed.getAsJsonObject();
            StringBuilder text = new StringBuilder();
            List<ToolCallRequest> toolCalls = new ArrayList<>();

            if (obj.has("choices") && obj.get("choices").isJsonArray()) {
                JsonArray choices = obj.getAsJsonArray("choices");
                if (!choices.isEmpty() && choices.get(0).isJsonObject()) {
                    JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
                    if (msg != null) {
                        if (msg.has("content") && msg.get("content").isJsonPrimitive()) {
                            text.append(msg.get("content").getAsString());
                        }
                        if (msg.has("tool_calls") && msg.get("tool_calls").isJsonArray()) {
                            for (JsonElement tcEl : msg.getAsJsonArray("tool_calls")) {
                                if (!tcEl.isJsonObject()) continue;
                                JsonObject tc = tcEl.getAsJsonObject();
                                JsonObject fn = tc.getAsJsonObject("function");
                                String id = tc.has("id") ? tc.get("id").getAsString() : "";
                                String name = fn != null && fn.has("name") ? fn.get("name").getAsString() : "";
                                String args = fn != null && fn.has("arguments") ? fn.get("arguments").getAsString() : "{}";
                                if (!name.isEmpty()) {
                                    toolCalls.add(new ToolCallRequest(id, name, args));
                                }
                            }
                        }
                    }
                }
            }
            int p = 0, c = 0, t = 0;
            if (obj.has("usage") && obj.get("usage").isJsonObject()) {
                JsonObject u = obj.getAsJsonObject("usage");
                p = getInt(u, "prompt_tokens", 0);
                c = getInt(u, "completion_tokens", 0);
                t = getInt(u, "total_tokens", p + c);
            }
            if (text.length() > 0) {
                listener.onDelta(text.toString());
            }
            ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, text.toString())
                    .modelId(modelId)
                    .toolCalls(toolCalls)
                    .status(ChatMessage.Status.COMPLETE)
                    .build();
            listener.onComplete(assistant, new AiChatListener.UsageInfo(p, c, t));
        } catch (RuntimeException e) {
            listener.onError(ErrorHandler.classifyException(providerType, e, false, false, secrets)
                    .formatDisplayMessage(), 0);
        }
    }

    public static JsonObject buildChatPayload(@NonNull AiChatRequest request,
                                              @NonNull String modelId,
                                              double temperature,
                                              int maxTokens,
                                              boolean stream) {
        return buildChatPayload(request, modelId, temperature, maxTokens, stream,
                request.getReasoningEffortOverride() != null
                        ? request.getReasoningEffortOverride() : ReasoningEffort.DEFAULT);
    }

    public static JsonObject buildChatPayload(@NonNull AiChatRequest request,
                                              @NonNull String modelId,
                                              double temperature,
                                              int maxTokens,
                                              boolean stream,
                                              @NonNull ReasoningEffort effort) {
        JsonObject root = new JsonObject();
        root.addProperty("model", modelId);
        root.addProperty("temperature", temperature);
        root.addProperty("max_tokens", maxTokens);
        root.addProperty("stream", stream);
        if (effort != ReasoningEffort.DEFAULT && effort != ReasoningEffort.OFF) {
            root.addProperty("reasoning_effort", effort.getApiValue());
        }

        JsonArray msgs = new JsonArray();
        for (ChatMessage msg : request.getMessages()) {
            if (msg.getStatus() == ChatMessage.Status.ERROR || msg.getStatus() == ChatMessage.Status.STREAMING) {
                continue;
            }
            if (msg.getRole() == ChatMessage.Role.ASSISTANT
                    && msg.getContent().isEmpty()
                    && msg.getToolCalls().isEmpty()) {
                continue;
            }
            JsonObject m = new JsonObject();
            m.addProperty("role", msg.getRole().toApiRole());
            m.addProperty("content", msg.getContent());
            if (msg.getRole() == ChatMessage.Role.TOOL) {
                if (msg.getToolCallId() != null) m.addProperty("tool_call_id", msg.getToolCallId());
                if (msg.getToolName() != null) m.addProperty("name", msg.getToolName());
            }
            if (msg.getRole() == ChatMessage.Role.ASSISTANT && !msg.getToolCalls().isEmpty()) {
                JsonArray tcs = new JsonArray();
                for (ToolCallRequest tc : msg.getToolCalls()) {
                    JsonObject tcObj = new JsonObject();
                    tcObj.addProperty("id", tc.getId());
                    tcObj.addProperty("type", "function");
                    JsonObject fn = new JsonObject();
                    fn.addProperty("name", tc.getName());
                    fn.addProperty("arguments", tc.getArgumentsJson());
                    tcObj.add("function", fn);
                    tcs.add(tcObj);
                }
                m.add("tool_calls", tcs);
            }
            msgs.add(m);
        }
        root.add("messages", msgs);

        if (!request.getTools().isEmpty()) {
            JsonArray toolsArr = new JsonArray();
            for (AiToolDefinition def : request.getTools()) {
                JsonObject wrapper = new JsonObject();
                wrapper.addProperty("type", "function");
                JsonObject fn = new JsonObject();
                fn.addProperty("name", def.getName());
                fn.addProperty("description", def.getDescription());
                try {
                    fn.add("parameters", JsonParser.parseString(def.getParametersJsonSchema()));
                } catch (RuntimeException e) {
                    fn.add("parameters", new JsonObject());
                }
                wrapper.add("function", fn);
                toolsArr.add(wrapper);
            }
            root.add("tools", toolsArr);
        }
        return root;
    }

    private static List<ToolCallRequest> finalizeTools(Map<Integer, ToolAccumulator> acc) {
        if (acc.isEmpty()) return Collections.emptyList();
        List<ToolCallRequest> out = new ArrayList<>();
        for (ToolAccumulator item : acc.values()) {
            if (!item.name.isEmpty()) {
                out.add(new ToolCallRequest(item.id, item.name, item.args.toString()));
            }
        }
        return out;
    }

    private static int getInt(JsonObject obj, String key, int defVal) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return defVal;
        try {
            return obj.get(key).getAsInt();
        } catch (RuntimeException e) {
            return defVal;
        }
    }

    private static final class ToolAccumulator {
        String id = "";
        String name = "";
        final StringBuilder args = new StringBuilder();
    }
}
