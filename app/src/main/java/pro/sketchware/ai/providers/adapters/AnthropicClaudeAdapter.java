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
import pro.sketchware.ai.model.AuthType;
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
import pro.sketchware.ai.security.LogRedactor;

/**
 * Official Anthropic Claude Messages API adapter (/v1/messages & /v1/models).
 * Enforces {@code x-api-key} and {@code anthropic-version: 2023-06-01} and accurately separates
 * Anthropic Console API access from consumer claude.ai web subscriptions.
 */
public final class AnthropicClaudeAdapter implements ProviderAdapter {

    public static final String ANTHROPIC_VERSION = "2023-06-01";
    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final ProviderMetadata metadata = new ProviderMetadata(
            ProviderType.ANTHROPIC_CLAUDE,
            "Anthropic Claude",
            "Native Anthropic /v1/messages SSE & /v1/models",
            ProviderType.ANTHROPIC_CLAUDE.getOfficialComplianceNote(),
            "Anthropic Console API Key (x-api-key)",
            Arrays.asList(ProviderAuthMethod.API_KEY, ProviderAuthMethod.CUSTOM_HEADER),
            R.drawable.ic_ai_logo_claude
    );

    @NonNull
    @Override
    public ProviderType getProviderType() {
        return ProviderType.ANTHROPIC_CLAUDE;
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
            AiProviderRepository.validateProvider(config, customHeaders);
            if (config.getAuthType().requiresSecret() && (credential == null || credential.trim().isEmpty())) {
                return new ProviderConnectionTester.ConnectionResult(false, 401, elapsedMs(startNs),
                        Collections.emptyList(), "Anthropic API key (x-api-key) is required");
            }

            OkHttpClient client = httpClient.newBuilder()
                    .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .writeTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .build();

            List<String> models = Collections.emptyList();
            String modelsPath = config.getModelsPath().isEmpty() ? "v1/models" : config.getModelsPath();
            String modelsUrl = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), modelsPath, config.isAllowLocalCleartext());

            Request modelsReq = applyAnthropicHeaders(
                    new Request.Builder().url(modelsUrl).header("Accept", "application/json").get(),
                    config, credential, customHeaders).build();

            try (Response resp = client.newCall(modelsReq).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.isSuccessful()) {
                    models = ProviderConnectionTester.parseModelIds(body);
                    String msg = models.isEmpty()
                            ? "Connected to Anthropic API (HTTP " + resp.code() + ")"
                            : "Connected to Claude (" + models.size() + " model(s) discovered)";
                    return new ProviderConnectionTester.ConnectionResult(
                            true, resp.code(), elapsedMs(startNs), models, msg);
                }
                if (resp.code() == 401 || resp.code() == 403) {
                    return new ProviderConnectionTester.ConnectionResult(
                            false, resp.code(), elapsedMs(startNs), Collections.emptyList(),
                            "Anthropic rejected key (HTTP " + resp.code() + "): "
                                    + AiHttpHeaders.extractErrorSummary(body, secrets)
                                    + ". Note: claude.ai web/Pro accounts do not grant Console API keys.");
                }
                if (resp.code() != 404 && resp.code() != 405 && resp.code() != 501) {
                    return new ProviderConnectionTester.ConnectionResult(
                            false, resp.code(), elapsedMs(startNs), Collections.emptyList(),
                            ErrorHandler.classifyHttpFailure(ProviderType.ANTHROPIC_CLAUDE, resp.code(), body, secrets)
                                    .formatDisplayMessage());
                }
            }

            // Probe minimal /v1/messages when /v1/models isn't exposed by a proxy
            String messagesPath = config.getChatCompletionsPath().isEmpty() ? "v1/messages" : config.getChatCompletionsPath();
            String messagesUrl = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), messagesPath, config.isAllowLocalCleartext());
            JsonObject probeBody = new JsonObject();
            probeBody.addProperty("model", config.getModelId().isEmpty() ? "claude-3-5-haiku-20241022" : config.getModelId());
            probeBody.addProperty("max_tokens", 1);
            JsonArray arr = new JsonArray();
            JsonObject u = new JsonObject();
            u.addProperty("role", "user");
            u.addProperty("content", "ping");
            arr.add(u);
            probeBody.add("messages", arr);

            Request msgReq = applyAnthropicHeaders(
                    new Request.Builder().url(messagesUrl).header("Accept", "application/json")
                            .post(RequestBody.create(probeBody.toString(), JSON_MEDIA)),
                    config, credential, customHeaders).build();

            try (Response resp = client.newCall(msgReq).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.isSuccessful()) {
                    return new ProviderConnectionTester.ConnectionResult(
                            true, resp.code(), elapsedMs(startNs), models,
                            "Connected to Anthropic Messages API (HTTP " + resp.code() + ")");
                }
                return new ProviderConnectionTester.ConnectionResult(
                        false, resp.code(), elapsedMs(startNs), models,
                        ErrorHandler.classifyHttpFailure(ProviderType.ANTHROPIC_CLAUDE, resp.code(), body, secrets)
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
        try {
            AiProviderRepository.validateProvider(config, customHeaders);
            String modelsPath = config.getModelsPath().isEmpty() ? "v1/models" : config.getModelsPath();
            String modelsUrl = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), modelsPath, config.isAllowLocalCleartext());
            Request req = applyAnthropicHeaders(
                    new Request.Builder().url(modelsUrl).header("Accept", "application/json").get(),
                    config, credential, customHeaders).build();
            OkHttpClient client = httpClient.newBuilder()
                    .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.isSuccessful()) {
                    List<ProviderModelInfo> parsed = ModelCapabilityInspector.inspectModels(
                            body, ProviderType.ANTHROPIC_CLAUDE);
                    if (!parsed.isEmpty()) return parsed;
                }
            }
        } catch (RuntimeException | IOException ignored) {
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
        List<String> secrets = AiHttpHeaders.collectSecrets(credential, customHeaders);
        StringBuilder contentAcc = new StringBuilder();
        try {
            AiProviderRepository.validateProvider(config, customHeaders);
            if (config.getAuthType().requiresSecret() && (credential == null || credential.trim().isEmpty())) {
                listener.onError(ErrorHandler.configurationError(
                        ProviderType.ANTHROPIC_CLAUDE,
                        "Anthropic API key is missing for " + config.getName()).formatDisplayMessage(), 401);
                return;
            }
            String modelId = request.getModelOverride() != null && !request.getModelOverride().trim().isEmpty()
                    ? request.getModelOverride().trim()
                    : config.getModelId().trim();
            if (modelId.isEmpty()) {
                listener.onError(ErrorHandler.unsupportedModel(
                        ProviderType.ANTHROPIC_CLAUDE, "", "No Claude model selected").formatDisplayMessage(), 400);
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

            String path = config.getChatCompletionsPath().isEmpty() ? "v1/messages" : config.getChatCompletionsPath();
            String url = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), path, config.isAllowLocalCleartext());

            ReasoningEffort effort = request.getReasoningEffortOverride() != null
                    ? request.getReasoningEffortOverride()
                    : config.getReasoningEffort();
            JsonObject payload = buildMessagesPayload(request, modelId, temperature, maxTokens, stream, effort);

            Request.Builder reqBuilder = applyAnthropicHeaders(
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
                            ProviderType.ANTHROPIC_CLAUDE, response.code(), errBody, secrets);
                    listener.onError(err.formatDisplayMessage(), response.code());
                    return;
                }
                if (body == null) {
                    listener.onError("Anthropic returned an empty response body", response.code());
                    return;
                }
                String ct = response.header("Content-Type", "");
                boolean isSse = stream && ct != null && ct.toLowerCase().contains("text/event-stream");
                if (isSse) {
                    streamAnthropicSse(body, handle, modelId, contentAcc, secrets, listener);
                } else {
                    String raw = body.string();
                    if (handle.isCancelled()) {
                        listener.onCancelled(contentAcc.toString());
                        return;
                    }
                    if (stream && (raw.startsWith("event:") || raw.startsWith("data:"))) {
                        parseBufferedAnthropicSse(raw, handle, modelId, contentAcc, secrets, listener);
                    } else {
                        parseJsonMessagesResponse(raw, modelId, secrets, listener);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            if (handle.isCancelled()) {
                listener.onCancelled(contentAcc.toString());
            } else {
                AiProviderError err = ErrorHandler.classifyException(
                        ProviderType.ANTHROPIC_CLAUDE, e, false, contentAcc.length() > 0, secrets);
                listener.onError(err.formatDisplayMessage(), err.getHttpCode());
            }
        } finally {
            handle.markCompleted();
        }
    }

    private void streamAnthropicSse(ResponseBody body,
                                    AiChatHandle handle,
                                    String modelId,
                                    StringBuilder contentAcc,
                                    List<String> secrets,
                                    AiChatListener listener) throws IOException {
        Map<Integer, AnthropicToolBlock> toolBlocks = new TreeMap<>();
        int[] usage = new int[2]; // [input, output]
        String[] streamError = {null};

        boolean terminalSeen = StreamingManager.readSseStream(body, handle, (eventName, payload) ->
                handleAnthropicSseEvent(eventName, payload, contentAcc, toolBlocks, usage, streamError, secrets, listener));

        if (handle.isCancelled()) {
            listener.onCancelled(contentAcc.toString());
            return;
        }
        if (streamError[0] != null) {
            listener.onError(streamError[0], 0);
            return;
        }
        if (!terminalSeen) {
            listener.onError(new AiProviderError(
                    AiProviderError.ErrorCategory.STREAM_INTERRUPTED,
                    0, true, false,
                    "Anthropic SSE stream closed before message_stop",
                    "Retry request.",
                    ProviderType.ANTHROPIC_CLAUDE
            ).formatDisplayMessage(), 0);
            return;
        }

        List<ToolCallRequest> toolCalls = finalizeToolBlocks(toolBlocks);
        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, contentAcc.toString())
                .modelId(modelId)
                .toolCalls(toolCalls)
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(
                usage[0], usage[1], usage[0] + usage[1]));
    }

    private void parseBufferedAnthropicSse(String raw,
                                           AiChatHandle handle,
                                           String modelId,
                                           StringBuilder contentAcc,
                                           List<String> secrets,
                                           AiChatListener listener) {
        Map<Integer, AnthropicToolBlock> toolBlocks = new TreeMap<>();
        int[] usage = new int[2];
        String[] streamError = {null};

        boolean terminalSeen = StreamingManager.readBufferedSse(raw, handle, (eventName, payload) ->
                handleAnthropicSseEvent(eventName, payload, contentAcc, toolBlocks, usage, streamError, secrets, listener));

        if (handle.isCancelled()) {
            listener.onCancelled(contentAcc.toString());
            return;
        }
        if (streamError[0] != null) {
            listener.onError(streamError[0], 0);
            return;
        }
        if (!terminalSeen) {
            listener.onError("Anthropic SSE response truncated before message_stop", 0);
            return;
        }
        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, contentAcc.toString())
                .modelId(modelId)
                .toolCalls(finalizeToolBlocks(toolBlocks))
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(usage[0], usage[1], usage[0] + usage[1]));
    }

    private static boolean handleAnthropicSseEvent(String eventName,
                                                   String payload,
                                                   StringBuilder contentAcc,
                                                   Map<Integer, AnthropicToolBlock> toolBlocks,
                                                   int[] usage,
                                                   String[] streamError,
                                                   List<String> secrets,
                                                   AiChatListener listener) {
        if ("[DONE]".equals(payload)) {
            return true;
        }
        try {
            JsonElement parsed = JsonParser.parseString(payload);
            if (!parsed.isJsonObject()) return false;
            JsonObject obj = parsed.getAsJsonObject();
            String type = obj.has("type") && obj.get("type").isJsonPrimitive()
                    ? obj.get("type").getAsString()
                    : eventName;

            if ("message_stop".equals(type)) {
                return true;
            }
            if ("error".equals(type)) {
                streamError[0] = AiHttpHeaders.extractErrorSummary(payload, secrets);
                return true;
            }
            if ("message_start".equals(type) && obj.has("message") && obj.get("message").isJsonObject()) {
                JsonObject msg = obj.getAsJsonObject("message");
                if (msg.has("usage") && msg.get("usage").isJsonObject()) {
                    usage[0] = getInt(msg.getAsJsonObject("usage"), "input_tokens", usage[0]);
                }
                return false;
            }
            if ("content_block_start".equals(type) && obj.has("content_block") && obj.get("content_block").isJsonObject()) {
                int index = getInt(obj, "index", 0);
                JsonObject block = obj.getAsJsonObject("content_block");
                String blockType = getString(block, "type");
                if ("tool_use".equals(blockType)) {
                    AnthropicToolBlock tb = new AnthropicToolBlock();
                    tb.id = getString(block, "id");
                    tb.name = getString(block, "name");
                    toolBlocks.put(index, tb);
                } else if ("text".equals(blockType)) {
                    String initial = getString(block, "text");
                    if (!initial.isEmpty()) {
                        contentAcc.append(initial);
                        listener.onDelta(initial);
                    }
                }
                return false;
            }
            if ("content_block_delta".equals(type) && obj.has("delta") && obj.get("delta").isJsonObject()) {
                int index = getInt(obj, "index", 0);
                JsonObject delta = obj.getAsJsonObject("delta");
                String deltaType = getString(delta, "type");
                if ("text_delta".equals(deltaType)) {
                    String text = getString(delta, "text");
                    if (!text.isEmpty()) {
                        contentAcc.append(text);
                        listener.onDelta(text);
                    }
                } else if ("input_json_delta".equals(deltaType)) {
                    AnthropicToolBlock tb = toolBlocks.get(index);
                    if (tb != null) {
                        tb.inputJson.append(getString(delta, "partial_json"));
                    }
                }
                return false;
            }
            if ("message_delta".equals(type) && obj.has("usage") && obj.get("usage").isJsonObject()) {
                usage[1] = getInt(obj.getAsJsonObject("usage"), "output_tokens", usage[1]);
                return false;
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    private void parseJsonMessagesResponse(String raw,
                                           String modelId,
                                           List<String> secrets,
                                           AiChatListener listener) {
        try {
            JsonElement el = JsonParser.parseString(raw);
            if (!el.isJsonObject()) {
                listener.onError("Unexpected non-JSON Anthropic response", 0);
                return;
            }
            JsonObject obj = el.getAsJsonObject();
            StringBuilder text = new StringBuilder();
            List<ToolCallRequest> toolCalls = new ArrayList<>();

            if (obj.has("content") && obj.get("content").isJsonArray()) {
                for (JsonElement item : obj.getAsJsonArray("content")) {
                    if (!item.isJsonObject()) continue;
                    JsonObject block = item.getAsJsonObject();
                    String type = getString(block, "type");
                    if ("text".equals(type)) {
                        text.append(getString(block, "text"));
                    } else if ("tool_use".equals(type)) {
                        String id = getString(block, "id");
                        String name = getString(block, "name");
                        JsonElement input = block.get("input");
                        String args = input != null ? input.toString() : "{}";
                        if (!name.isEmpty()) {
                            toolCalls.add(new ToolCallRequest(id, name, args));
                        }
                    }
                }
            }
            int inTok = 0, outTok = 0;
            if (obj.has("usage") && obj.get("usage").isJsonObject()) {
                JsonObject u = obj.getAsJsonObject("usage");
                inTok = getInt(u, "input_tokens", 0);
                outTok = getInt(u, "output_tokens", 0);
            }
            if (text.length() > 0) {
                listener.onDelta(text.toString());
            }
            ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, text.toString())
                    .modelId(modelId)
                    .toolCalls(toolCalls)
                    .status(ChatMessage.Status.COMPLETE)
                    .build();
            listener.onComplete(assistant, new AiChatListener.UsageInfo(inTok, outTok, inTok + outTok));
        } catch (RuntimeException e) {
            listener.onError(ErrorHandler.classifyException(
                    ProviderType.ANTHROPIC_CLAUDE, e, false, false, secrets).formatDisplayMessage(), 0);
        }
    }

    public static JsonObject buildMessagesPayload(@NonNull AiChatRequest request,
                                                  @NonNull String modelId,
                                                  double temperature,
                                                  int maxTokens,
                                                  boolean stream) {
        return buildMessagesPayload(request, modelId, temperature, maxTokens, stream,
                request.getReasoningEffortOverride() != null
                        ? request.getReasoningEffortOverride() : ReasoningEffort.DEFAULT);
    }

    public static JsonObject buildMessagesPayload(@NonNull AiChatRequest request,
                                                  @NonNull String modelId,
                                                  double temperature,
                                                  int maxTokens,
                                                  boolean stream,
                                                  @NonNull ReasoningEffort effort) {
        JsonObject root = new JsonObject();
        root.addProperty("model", modelId);
        int effectiveMax = Math.max(1, maxTokens);
        int thinkingBudget = switch (effort) {
            case LOW -> 1024;
            case MEDIUM -> 4096;
            case HIGH -> 8192;
            default -> 0;
        };
        if (thinkingBudget > 0) {
            if (effectiveMax <= thinkingBudget) {
                effectiveMax = thinkingBudget + 1024;
            }
            JsonObject thinking = new JsonObject();
            thinking.addProperty("type", "enabled");
            thinking.addProperty("budget_tokens", thinkingBudget);
            root.add("thinking", thinking);
            // Anthropic requires temperature=1 when thinking is enabled
            root.addProperty("temperature", 1.0);
        } else {
            root.addProperty("temperature", Math.min(1.0, Math.max(0.0, temperature)));
        }
        root.addProperty("max_tokens", effectiveMax);
        root.addProperty("stream", stream);

        StringBuilder systemBuf = new StringBuilder();
        JsonArray messagesArr = new JsonArray();

        for (ChatMessage msg : request.getMessages()) {
            if (msg.getStatus() == ChatMessage.Status.ERROR || msg.getStatus() == ChatMessage.Status.STREAMING) {
                continue;
            }
            if (msg.getRole() == ChatMessage.Role.SYSTEM) {
                if (systemBuf.length() > 0) systemBuf.append("\n\n");
                systemBuf.append(msg.getContent());
                continue;
            }
            if (msg.getRole() == ChatMessage.Role.USER) {
                if (msg.getContent().trim().isEmpty()) continue;
                JsonObject u = new JsonObject();
                u.addProperty("role", "user");
                u.addProperty("content", msg.getContent());
                messagesArr.add(u);
                continue;
            }
            if (msg.getRole() == ChatMessage.Role.ASSISTANT) {
                if (msg.getContent().isEmpty() && msg.getToolCalls().isEmpty()) {
                    continue;
                }
                JsonObject a = new JsonObject();
                a.addProperty("role", "assistant");
                if (msg.getToolCalls().isEmpty()) {
                    a.addProperty("content", msg.getContent());
                } else {
                    JsonArray contentArr = new JsonArray();
                    if (!msg.getContent().isEmpty()) {
                        JsonObject tb = new JsonObject();
                        tb.addProperty("type", "text");
                        tb.addProperty("text", msg.getContent());
                        contentArr.add(tb);
                    }
                    for (ToolCallRequest tc : msg.getToolCalls()) {
                        JsonObject tu = new JsonObject();
                        tu.addProperty("type", "tool_use");
                        tu.addProperty("id", tc.getId());
                        tu.addProperty("name", tc.getName());
                        try {
                            JsonElement parsedArgs = JsonParser.parseString(tc.getArgumentsJson());
                            tu.add("input", parsedArgs.isJsonObject() ? parsedArgs : new JsonObject());
                        } catch (RuntimeException e) {
                            tu.add("input", new JsonObject());
                        }
                        contentArr.add(tu);
                    }
                    a.add("content", contentArr);
                }
                messagesArr.add(a);
                continue;
            }
            if (msg.getRole() == ChatMessage.Role.TOOL) {
                JsonObject toolResBlock = new JsonObject();
                toolResBlock.addProperty("type", "tool_result");
                toolResBlock.addProperty("tool_use_id",
                        msg.getToolCallId() != null ? msg.getToolCallId() : "tool_call");
                toolResBlock.addProperty("content", msg.getContent());

                // Batch adjacent tool_result blocks into one user turn per Anthropic schema
                JsonObject last = !messagesArr.isEmpty()
                        ? messagesArr.get(messagesArr.size() - 1).getAsJsonObject()
                        : null;
                if (last != null && "user".equals(getString(last, "role"))
                        && last.has("content") && last.get("content").isJsonArray()) {
                    last.getAsJsonArray("content").add(toolResBlock);
                } else {
                    JsonObject trMsg = new JsonObject();
                    trMsg.addProperty("role", "user");
                    JsonArray contentArr = new JsonArray();
                    contentArr.add(toolResBlock);
                    trMsg.add("content", contentArr);
                    messagesArr.add(trMsg);
                }
            }
        }

        if (systemBuf.length() > 0) {
            root.addProperty("system", systemBuf.toString());
        }
        root.add("messages", messagesArr);

        if (!request.getTools().isEmpty()) {
            JsonArray toolsArr = new JsonArray();
            for (AiToolDefinition def : request.getTools()) {
                JsonObject tool = new JsonObject();
                tool.addProperty("name", def.getName());
                tool.addProperty("description", def.getDescription());
                try {
                    tool.add("input_schema", JsonParser.parseString(def.getParametersJsonSchema()));
                } catch (RuntimeException e) {
                    tool.add("input_schema", new JsonObject());
                }
                toolsArr.add(tool);
            }
            root.add("tools", toolsArr);
        }
        return root;
    }

    private static Request.Builder applyAnthropicHeaders(Request.Builder builder,
                                                         AiProviderConfig config,
                                                         @Nullable String credential,
                                                         @Nullable Map<String, String> customHeaders) {
        builder.header("anthropic-version", ANTHROPIC_VERSION);
        String headerName = config.getAuthHeaderName().isEmpty()
                ? (config.getAuthType() == AuthType.BEARER_TOKEN ? "Authorization" : "x-api-key")
                : config.getAuthHeaderName();
        return AiHttpHeaders.apply(builder, config.getAuthType(), headerName, credential, customHeaders);
    }

    private static List<ToolCallRequest> finalizeToolBlocks(Map<Integer, AnthropicToolBlock> map) {
        if (map.isEmpty()) return Collections.emptyList();
        List<ToolCallRequest> out = new ArrayList<>();
        for (AnthropicToolBlock b : map.values()) {
            if (!b.name.isEmpty()) {
                String json = b.inputJson.toString().trim();
                out.add(new ToolCallRequest(b.id, b.name, json.isEmpty() ? "{}" : json));
            }
        }
        return out;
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

    private static long elapsedMs(long startNs) {
        return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs));
    }

    private static final class AnthropicToolBlock {
        String id = "";
        String name = "";
        final StringBuilder inputJson = new StringBuilder();
    }
}
