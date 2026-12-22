package pro.sketchware.ai.network;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiToolDefinition;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ToolCallRequest;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.ai.security.LogRedactor;

/**
 * OpenAI-compatible and Custom URL chat completions client supporting SSE streaming,
 * non-streaming JSON responses, tool-call assembly, cancellation, and secret redaction.
 */
public final class OpenAiChatClient {

    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");
    private static final OkHttpClient BASE_CLIENT = new OkHttpClient();

    public AiChatHandle sendChat(@NonNull AiProviderConfig config,
                                 @Nullable String apiKey,
                                 @Nullable Map<String, String> customHeaders,
                                 @NonNull AiChatRequest request,
                                 @NonNull AiChatListener listener) {
        List<String> secrets = AiHttpHeaders.collectSecrets(apiKey, customHeaders);
        AiProviderRepository.validateProvider(config, customHeaders);

        if (config.getAuthType().requiresSecret() && (apiKey == null || apiKey.trim().isEmpty())) {
            throw new IllegalArgumentException("API key / secret is missing for " + config.getName());
        }

        String modelId = request.getModelOverride() != null ? request.getModelOverride() : config.getModelId();
        if (modelId.isEmpty()) {
            throw new IllegalArgumentException("Model identifier is required for " + config.getName());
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

        JsonObject payload = buildRequestJson(request, modelId, temperature, maxTokens, stream);

        Request.Builder httpBuilder = new Request.Builder()
                .url(chatUrl)
                .header("Accept", stream ? "text/event-stream, application/json" : "application/json")
                .post(RequestBody.create(payload.toString(), JSON_MEDIA_TYPE));
        AiHttpHeaders.apply(httpBuilder, config, apiKey, customHeaders);

        OkHttpClient client = BASE_CLIENT.newBuilder()
                .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                .writeTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                .build();

        Call call = client.newCall(httpBuilder.build());
        AiChatHandle handle = new AiChatHandle(call);

        Thread worker = new Thread(() -> executeCall(call, handle, modelId, stream, secrets, listener),
                "AiStudio-ChatCall");
        worker.setDaemon(true);
        worker.start();
        return handle;
    }

    private void executeCall(Call call,
                             AiChatHandle handle,
                             String modelId,
                             boolean expectedStream,
                             List<String> secrets,
                             AiChatListener listener) {
        StringBuilder contentAcc = new StringBuilder();
        try {
            listener.onStarted();
            try (Response response = call.execute()) {
                if (handle.isCancelled()) {
                    listener.onCancelled(contentAcc.toString());
                    return;
                }
                ResponseBody body = response.body();
                if (!response.isSuccessful()) {
                    String errBody = body != null ? body.string() : "";
                    listener.onError("HTTP " + response.code() + ": "
                            + AiHttpHeaders.extractErrorSummary(errBody, secrets), response.code());
                    return;
                }
                if (body == null) {
                    listener.onError("Server returned an empty response body", response.code());
                    return;
                }

                String contentType = response.header("Content-Type", "");
                boolean isSse = expectedStream && contentType != null
                        && contentType.toLowerCase().contains("text/event-stream");

                if (isSse) {
                    readSseStream(body, handle, modelId, contentAcc, secrets, listener);
                } else {
                    String raw = body.string();
                    if (handle.isCancelled()) {
                        listener.onCancelled(contentAcc.toString());
                        return;
                    }
                    // Some OpenAI proxies send SSE without text/event-stream Content-Type.
                    if (expectedStream && raw.startsWith("data:")) {
                        parseSseText(raw, handle, modelId, contentAcc, secrets, listener);
                    } else {
                        parseJsonCompletion(raw, modelId, secrets, listener);
                    }
                }
            }
        } catch (IOException e) {
            if (handle.isCancelled()) {
                listener.onCancelled(contentAcc.toString());
            } else {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                listener.onError(LogRedactor.redact(msg, secrets), 0);
            }
        } catch (RuntimeException e) {
            if (handle.isCancelled()) {
                listener.onCancelled(contentAcc.toString());
            } else {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                listener.onError(LogRedactor.redact(msg, secrets), 0);
            }
        } finally {
            handle.markCompleted();
        }
    }

    private void readSseStream(ResponseBody body,
                               AiChatHandle handle,
                               String modelId,
                               StringBuilder contentAcc,
                               List<String> secrets,
                               AiChatListener listener) throws IOException {
        Map<Integer, ToolCallAccumulator> toolAccumulators = new TreeMap<>();
        int[] usageVals = new int[3];
        StringBuilder eventData = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(body.byteStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (handle.isCancelled()) {
                    listener.onCancelled(contentAcc.toString());
                    return;
                }
                if (line.isEmpty()) {
                    if (eventData.length() > 0) {
                        boolean done = handleSseEventPayload(
                                eventData.toString(), modelId, contentAcc, toolAccumulators,
                                usageVals, secrets, listener);
                        eventData.setLength(0);
                        if (done) {
                            break;
                        }
                    }
                    continue;
                }
                if (line.startsWith(":")) {
                    continue;
                }
                if (line.startsWith("data:")) {
                    if (eventData.length() > 0) {
                        eventData.append('\n');
                    }
                    eventData.append(line.substring(5).trim());
                }
            }
        }

        if (handle.isCancelled()) {
            listener.onCancelled(contentAcc.toString());
            return;
        }
        if (eventData.length() > 0) {
            handleSseEventPayload(eventData.toString(), modelId, contentAcc,
                    toolAccumulators, usageVals, secrets, listener);
        }

        List<ToolCallRequest> toolCalls = finalizeToolCalls(toolAccumulators);
        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, contentAcc.toString())
                .modelId(modelId)
                .toolCalls(toolCalls)
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(usageVals[0], usageVals[1], usageVals[2]));
    }

    private void parseSseText(String raw,
                              AiChatHandle handle,
                              String modelId,
                              StringBuilder contentAcc,
                              List<String> secrets,
                              AiChatListener listener) {
        Map<Integer, ToolCallAccumulator> toolAccumulators = new TreeMap<>();
        int[] usageVals = new int[3];
        for (String line : raw.split("\\r?\\n")) {
            if (handle.isCancelled()) {
                listener.onCancelled(contentAcc.toString());
                return;
            }
            if (line.startsWith("data:")) {
                boolean done = handleSseEventPayload(line.substring(5).trim(), modelId, contentAcc,
                        toolAccumulators, usageVals, secrets, listener);
                if (done) break;
            }
        }
        List<ToolCallRequest> toolCalls = finalizeToolCalls(toolAccumulators);
        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, contentAcc.toString())
                .modelId(modelId)
                .toolCalls(toolCalls)
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(usageVals[0], usageVals[1], usageVals[2]));
    }

    private boolean handleSseEventPayload(String data,
                                          String modelId,
                                          StringBuilder contentAcc,
                                          Map<Integer, ToolCallAccumulator> toolAccumulators,
                                          int[] usageVals,
                                          List<String> secrets,
                                          AiChatListener listener) {
        if ("[DONE]".equals(data)) {
            return true;
        }
        JsonElement parsed = JsonParser.parseString(data);
        if (!parsed.isJsonObject()) {
            return false;
        }
        JsonObject root = parsed.getAsJsonObject();
        if (root.has("error")) {
            throw new IllegalStateException(AiHttpHeaders.extractErrorSummary(data, secrets));
        }
        extractUsage(root, usageVals);

        if (root.has("choices") && root.get("choices").isJsonArray()) {
            JsonArray choices = root.getAsJsonArray("choices");
            if (choices.size() > 0 && choices.get(0).isJsonObject()) {
                JsonObject choice = choices.get(0).getAsJsonObject();
                JsonObject delta = choice.has("delta") && choice.get("delta").isJsonObject()
                        ? choice.getAsJsonObject("delta")
                        : (choice.has("message") && choice.get("message").isJsonObject()
                        ? choice.getAsJsonObject("message") : null);
                if (delta != null) {
                    if (delta.has("content") && delta.get("content").isJsonPrimitive()) {
                        String chunk = delta.get("content").getAsString();
                        if (!chunk.isEmpty()) {
                            contentAcc.append(chunk);
                            listener.onDelta(chunk);
                        }
                    }
                    if (delta.has("tool_calls") && delta.get("tool_calls").isJsonArray()) {
                        accumulateToolCalls(delta.getAsJsonArray("tool_calls"), toolAccumulators);
                    }
                }
            }
        }
        return false;
    }

    private void parseJsonCompletion(String raw,
                                     String modelId,
                                     List<String> secrets,
                                     AiChatListener listener) {
        JsonElement parsed = JsonParser.parseString(raw);
        if (!parsed.isJsonObject()) {
            listener.onError("Unexpected non-JSON completion payload", 200);
            return;
        }
        JsonObject root = parsed.getAsJsonObject();
        if (root.has("error")) {
            listener.onError(AiHttpHeaders.extractErrorSummary(raw, secrets), 200);
            return;
        }
        int[] usageVals = new int[3];
        extractUsage(root, usageVals);

        String content = "";
        List<ToolCallRequest> toolCalls = new ArrayList<>();
        if (root.has("choices") && root.get("choices").isJsonArray()) {
            JsonArray choices = root.getAsJsonArray("choices");
            if (choices.size() > 0 && choices.get(0).isJsonObject()) {
                JsonObject choice = choices.get(0).getAsJsonObject();
                if (choice.has("message") && choice.get("message").isJsonObject()) {
                    JsonObject msg = choice.getAsJsonObject("message");
                    if (msg.has("content") && msg.get("content").isJsonPrimitive()) {
                        content = msg.get("content").getAsString();
                    }
                    if (msg.has("tool_calls") && msg.get("tool_calls").isJsonArray()) {
                        Map<Integer, ToolCallAccumulator> acc = new TreeMap<>();
                        accumulateToolCalls(msg.getAsJsonArray("tool_calls"), acc);
                        toolCalls = finalizeToolCalls(acc);
                    }
                }
            }
        }
        if (!content.isEmpty()) {
            listener.onDelta(content);
        }
        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, content)
                .modelId(modelId)
                .toolCalls(toolCalls)
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(usageVals[0], usageVals[1], usageVals[2]));
    }

    static JsonObject buildRequestJson(AiChatRequest request,
                                       String modelId,
                                       double temperature,
                                       int maxTokens,
                                       boolean stream) {
        JsonObject payload = new JsonObject();
        payload.addProperty("model", modelId);
        payload.addProperty("temperature", temperature);
        payload.addProperty("max_tokens", maxTokens);
        payload.addProperty("stream", stream);

        JsonArray messagesJson = new JsonArray();
        for (ChatMessage msg : request.getMessages()) {
            JsonObject mObj = new JsonObject();
            mObj.addProperty("role", msg.getRole().toApiRole());
            mObj.addProperty("content", msg.getContent());
            if (!msg.getToolCallId().isEmpty()) {
                mObj.addProperty("tool_call_id", msg.getToolCallId());
            }
            if (!msg.getToolCalls().isEmpty()) {
                JsonArray tcArr = new JsonArray();
                for (ToolCallRequest tc : msg.getToolCalls()) {
                    JsonObject tcObj = new JsonObject();
                    tcObj.addProperty("id", tc.getId());
                    tcObj.addProperty("type", "function");
                    JsonObject fn = new JsonObject();
                    fn.addProperty("name", tc.getName());
                    fn.addProperty("arguments", tc.getArgumentsJson());
                    tcObj.add("function", fn);
                    tcArr.add(tcObj);
                }
                mObj.add("tool_calls", tcArr);
            }
            messagesJson.add(mObj);
        }
        payload.add("messages", messagesJson);

        if (!request.getTools().isEmpty()) {
            JsonArray toolsArr = new JsonArray();
            for (AiToolDefinition tool : request.getTools()) {
                JsonObject tObj = new JsonObject();
                tObj.addProperty("type", "function");
                JsonObject fn = new JsonObject();
                fn.addProperty("name", tool.getName());
                fn.addProperty("description", tool.getDescription());
                fn.add("parameters", JsonParser.parseString(tool.getParametersJsonSchema()));
                tObj.add("function", fn);
                toolsArr.add(tObj);
            }
            payload.add("tools", toolsArr);
        }
        return payload;
    }

    private static void accumulateToolCalls(JsonArray arr, Map<Integer, ToolCallAccumulator> map) {
        for (int i = 0; i < arr.size(); i++) {
            JsonElement el = arr.get(i);
            if (!el.isJsonObject()) continue;
            JsonObject tc = el.getAsJsonObject();
            int index = tc.has("index") && tc.get("index").isJsonPrimitive()
                    ? tc.get("index").getAsInt() : i;
            ToolCallAccumulator acc = map.computeIfAbsent(index, k -> new ToolCallAccumulator());
            if (tc.has("id") && tc.get("id").isJsonPrimitive()) {
                acc.id = tc.get("id").getAsString();
            }
            if (tc.has("function") && tc.get("function").isJsonObject()) {
                JsonObject fn = tc.getAsJsonObject("function");
                if (fn.has("name") && fn.get("name").isJsonPrimitive()) {
                    acc.name.append(fn.get("name").getAsString());
                }
                if (fn.has("arguments") && fn.get("arguments").isJsonPrimitive()) {
                    acc.arguments.append(fn.get("arguments").getAsString());
                }
            }
        }
    }

    private static List<ToolCallRequest> finalizeToolCalls(Map<Integer, ToolCallAccumulator> map) {
        List<ToolCallRequest> list = new ArrayList<>();
        for (ToolCallAccumulator acc : map.values()) {
            list.add(new ToolCallRequest(acc.id, acc.name.toString(), acc.arguments.toString()));
        }
        return list;
    }

    private static void extractUsage(JsonObject root, int[] usageVals) {
        if (!root.has("usage") || !root.get("usage").isJsonObject()) return;
        JsonObject usage = root.getAsJsonObject("usage");
        if (usage.has("prompt_tokens") && usage.get("prompt_tokens").isJsonPrimitive()) {
            usageVals[0] = usage.get("prompt_tokens").getAsInt();
        }
        if (usage.has("completion_tokens") && usage.get("completion_tokens").isJsonPrimitive()) {
            usageVals[1] = usage.get("completion_tokens").getAsInt();
        }
        if (usage.has("total_tokens") && usage.get("total_tokens").isJsonPrimitive()) {
            usageVals[2] = usage.get("total_tokens").getAsInt();
        }
    }

    private static final class ToolCallAccumulator {
        String id = "";
        final StringBuilder name = new StringBuilder();
        final StringBuilder arguments = new StringBuilder();
    }
}
