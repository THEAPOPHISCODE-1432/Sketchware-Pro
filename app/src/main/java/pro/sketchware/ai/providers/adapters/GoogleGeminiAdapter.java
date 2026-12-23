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
import java.util.UUID;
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
 * Official Google Gemini REST API adapter supporting BOTH:
 * - OAuth 2.0 Authorization Code + PKCE (Bearer token + optional x-goog-user-project)
 * - Gemini Developer API Key (x-goog-api-key header, never in URL logs)
 * Supports native generateContent / streamGenerateContent?alt=sse AND OpenAI-compat URLs.
 */
public final class GoogleGeminiAdapter implements ProviderAdapter {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final ProviderMetadata metadata = new ProviderMetadata(
            ProviderType.GOOGLE_GEMINI,
            "Google Gemini",
            "Official Google OAuth 2.0 (PKCE) & Gemini API Key",
            ProviderType.GOOGLE_GEMINI.getOfficialComplianceNote(),
            "Google OAuth 2.0 PKCE or Gemini API Key",
            Arrays.asList(ProviderAuthMethod.OAUTH2_PKCE, ProviderAuthMethod.API_KEY),
            R.drawable.ic_ai_logo_gemini
    );

    @NonNull
    @Override
    public ProviderType getProviderType() {
        return ProviderType.GOOGLE_GEMINI;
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
        if (isOpenAiCompatEndpoint(config)) {
            return new ProviderConnectionTester().testConnection(config, credential, customHeaders);
        }

        long startNs = System.nanoTime();
        List<String> secrets = AiHttpHeaders.collectSecrets(credential, customHeaders);
        try {
            AiProviderRepository.validateProvider(config, customHeaders);
            if (credential == null || credential.trim().isEmpty()) {
                return new ProviderConnectionTester.ConnectionResult(false, 401, elapsedMs(startNs),
                        Collections.emptyList(), "Google OAuth token or Gemini API key is required");
            }

            OkHttpClient client = httpClient.newBuilder()
                    .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .writeTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .build();

            String modelsPath = config.getModelsPath().isEmpty() ? "v1beta/models" : config.getModelsPath();
            String url = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), modelsPath, config.isAllowLocalCleartext());

            Request req = applyGoogleAuth(
                    new Request.Builder().url(url).header("Accept", "application/json").get(),
                    config, credential, customHeaders).build();

            try (Response resp = client.newCall(req).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.isSuccessful()) {
                    List<String> discovered = parseGeminiModelIds(body);
                    String msg = discovered.isEmpty()
                            ? "Connected to Gemini API (HTTP " + resp.code() + ")"
                            : "Connected to Gemini (" + discovered.size() + " model(s) discovered)";
                    return new ProviderConnectionTester.ConnectionResult(
                            true, resp.code(), elapsedMs(startNs), discovered, msg);
                }
                return new ProviderConnectionTester.ConnectionResult(
                        false, resp.code(), elapsedMs(startNs), Collections.emptyList(),
                        ErrorHandler.classifyHttpFailure(ProviderType.GOOGLE_GEMINI, resp.code(), body, secrets)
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
        if (isOpenAiCompatEndpoint(config)) {
            return new OpenAiProviderAdapter(ProviderType.GOOGLE_GEMINI)
                    .listSupportedModels(config, credential, customHeaders, httpClient);
        }
        try {
            AiProviderRepository.validateProvider(config, customHeaders);
            String modelsPath = config.getModelsPath().isEmpty() ? "v1beta/models" : config.getModelsPath();
            String url = EndpointValidator.resolveEndpointUrl(
                    config.getBaseUrl(), modelsPath, config.isAllowLocalCleartext());
            Request req = applyGoogleAuth(
                    new Request.Builder().url(url).header("Accept", "application/json").get(),
                    config, credential, customHeaders).build();
            OkHttpClient client = httpClient.newBuilder()
                    .connectTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .readTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS)
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (resp.isSuccessful()) {
                    List<ProviderModelInfo> parsed = ModelCapabilityInspector.inspectModels(
                            body, ProviderType.GOOGLE_GEMINI);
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
        if (isOpenAiCompatEndpoint(config)) {
            new OpenAiProviderAdapter(ProviderType.GOOGLE_GEMINI)
                    .executeChat(config, credential, customHeaders, request, handle, httpClient, listener);
            return;
        }

        List<String> secrets = AiHttpHeaders.collectSecrets(credential, customHeaders);
        StringBuilder contentAcc = new StringBuilder();
        try {
            AiProviderRepository.validateProvider(config, customHeaders);
            if (credential == null || credential.trim().isEmpty()) {
                listener.onError(ErrorHandler.configurationError(
                        ProviderType.GOOGLE_GEMINI,
                        "Google Gemini credentials missing").formatDisplayMessage(), 401);
                return;
            }
            String modelId = request.getModelOverride() != null && !request.getModelOverride().trim().isEmpty()
                    ? normalizeModelId(request.getModelOverride().trim())
                    : normalizeModelId(config.getModelId().trim());
            if (modelId.isEmpty()) {
                listener.onError(ErrorHandler.unsupportedModel(
                        ProviderType.GOOGLE_GEMINI, "", "No Gemini model selected").formatDisplayMessage(), 400);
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

            String endpointUrl = resolveGenerateUrl(config, modelId, stream);
            ReasoningEffort effort = request.getReasoningEffortOverride() != null
                    ? request.getReasoningEffortOverride()
                    : config.getReasoningEffort();
            JsonObject payload = buildGenerateContentPayload(request, temperature, maxTokens, effort);

            Request.Builder reqBuilder = applyGoogleAuth(
                    new Request.Builder().url(endpointUrl)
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
                            ProviderType.GOOGLE_GEMINI, response.code(), errBody, secrets);
                    listener.onError(err.formatDisplayMessage(), response.code());
                    return;
                }
                if (body == null) {
                    listener.onError("Gemini returned an empty response body", response.code());
                    return;
                }
                String ct = response.header("Content-Type", "");
                boolean isSse = stream && ct != null && ct.toLowerCase().contains("text/event-stream");
                if (isSse) {
                    streamGeminiSse(body, handle, modelId, contentAcc, listener);
                } else {
                    String raw = body.string();
                    if (handle.isCancelled()) {
                        listener.onCancelled(contentAcc.toString());
                        return;
                    }
                    if (stream && raw.startsWith("data:")) {
                        parseBufferedGeminiSse(raw, handle, modelId, contentAcc, listener);
                    } else {
                        parseJsonGenerateResponse(raw, modelId, secrets, listener);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            if (handle.isCancelled()) {
                listener.onCancelled(contentAcc.toString());
            } else {
                AiProviderError err = ErrorHandler.classifyException(
                        ProviderType.GOOGLE_GEMINI, e, false, contentAcc.length() > 0, secrets);
                listener.onError(err.formatDisplayMessage(), err.getHttpCode());
            }
        } finally {
            handle.markCompleted();
        }
    }

    private void streamGeminiSse(ResponseBody body,
                                 AiChatHandle handle,
                                 String modelId,
                                 StringBuilder contentAcc,
                                 AiChatListener listener) throws IOException {
        List<ToolCallRequest> toolCalls = new ArrayList<>();
        int[] usage = new int[3];
        boolean[] finished = {false};

        boolean terminal = StreamingManager.readSseStream(body, handle, (eventName, payload) ->
                consumeGeminiChunk(payload, contentAcc, toolCalls, usage, finished, listener));

        if (handle.isCancelled()) {
            listener.onCancelled(contentAcc.toString());
            return;
        }
        if (!terminal && !finished[0]) {
            listener.onError(new AiProviderError(
                    AiProviderError.ErrorCategory.STREAM_INTERRUPTED,
                    0, true, false,
                    "Gemini SSE stream ended unexpectedly without finishReason",
                    "Retry request.",
                    ProviderType.GOOGLE_GEMINI
            ).formatDisplayMessage(), 0);
            return;
        }
        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, contentAcc.toString())
                .modelId(modelId)
                .toolCalls(toolCalls)
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(usage[0], usage[1], usage[2]));
    }

    private void parseBufferedGeminiSse(String raw,
                                        AiChatHandle handle,
                                        String modelId,
                                        StringBuilder contentAcc,
                                        AiChatListener listener) {
        List<ToolCallRequest> toolCalls = new ArrayList<>();
        int[] usage = new int[3];
        boolean[] finished = {false};

        boolean terminal = StreamingManager.readBufferedSse(raw, handle, (eventName, payload) ->
                consumeGeminiChunk(payload, contentAcc, toolCalls, usage, finished, listener));

        if (handle.isCancelled()) {
            listener.onCancelled(contentAcc.toString());
            return;
        }
        if (!terminal && !finished[0] && contentAcc.length() == 0 && toolCalls.isEmpty()) {
            listener.onError("Malformed SSE response from Gemini", 0);
            return;
        }
        ChatMessage assistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, contentAcc.toString())
                .modelId(modelId)
                .toolCalls(toolCalls)
                .status(ChatMessage.Status.COMPLETE)
                .build();
        listener.onComplete(assistant, new AiChatListener.UsageInfo(usage[0], usage[1], usage[2]));
    }

    private static boolean consumeGeminiChunk(String payload,
                                              StringBuilder contentAcc,
                                              List<ToolCallRequest> toolCalls,
                                              int[] usage,
                                              boolean[] finished,
                                              AiChatListener listener) {
        if ("[DONE]".equals(payload)) {
            finished[0] = true;
            return true;
        }
        try {
            JsonElement parsed = JsonParser.parseString(payload);
            if (!parsed.isJsonObject()) return false;
            JsonObject obj = parsed.getAsJsonObject();

            if (obj.has("usageMetadata") && obj.get("usageMetadata").isJsonObject()) {
                JsonObject u = obj.getAsJsonObject("usageMetadata");
                usage[0] = getInt(u, "promptTokenCount", usage[0]);
                usage[1] = getInt(u, "candidatesTokenCount", usage[1]);
                usage[2] = getInt(u, "totalTokenCount", usage[0] + usage[1]);
            }

            if (obj.has("candidates") && obj.get("candidates").isJsonArray()) {
                JsonArray cands = obj.getAsJsonArray("candidates");
                if (!cands.isEmpty() && cands.get(0).isJsonObject()) {
                    JsonObject cand = cands.get(0).getAsJsonObject();
                    if (cand.has("finishReason") && cand.get("finishReason").isJsonPrimitive()) {
                        String fr = cand.get("finishReason").getAsString();
                        if (!fr.isEmpty()) {
                            finished[0] = true;
                        }
                    }
                    extractParts(cand.getAsJsonObject("content"), contentAcc, toolCalls, true, listener);
                }
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    private void parseJsonGenerateResponse(String raw,
                                           String modelId,
                                           List<String> secrets,
                                           AiChatListener listener) {
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            JsonObject obj = null;
            if (parsed.isJsonArray() && !parsed.getAsJsonArray().isEmpty()
                    && parsed.getAsJsonArray().get(0).isJsonObject()) {
                obj = parsed.getAsJsonArray().get(0).getAsJsonObject();
            } else if (parsed.isJsonObject()) {
                obj = parsed.getAsJsonObject();
            }
            if (obj == null) {
                listener.onError("Unexpected non-JSON Gemini response", 0);
                return;
            }
            if (obj.has("error") && obj.get("error").isJsonObject()) {
                int errCode = getInt(obj.getAsJsonObject("error"), "code", 500);
                AiProviderError err = ErrorHandler.classifyHttpFailure(
                        ProviderType.GOOGLE_GEMINI, errCode, raw, secrets);
                listener.onError(err.formatDisplayMessage(), errCode);
                return;
            }
            StringBuilder text = new StringBuilder();
            List<ToolCallRequest> toolCalls = new ArrayList<>();

            if (obj.has("candidates") && obj.get("candidates").isJsonArray()) {
                JsonArray cands = obj.getAsJsonArray("candidates");
                if (!cands.isEmpty() && cands.get(0).isJsonObject()) {
                    JsonObject cand = cands.get(0).getAsJsonObject();
                    extractParts(cand.getAsJsonObject("content"), text, toolCalls, false, listener);
                }
            }
            int p = 0, c = 0, t = 0;
            if (obj.has("usageMetadata") && obj.get("usageMetadata").isJsonObject()) {
                JsonObject u = obj.getAsJsonObject("usageMetadata");
                p = getInt(u, "promptTokenCount", 0);
                c = getInt(u, "candidatesTokenCount", 0);
                t = getInt(u, "totalTokenCount", p + c);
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
            listener.onError(ErrorHandler.classifyException(
                    ProviderType.GOOGLE_GEMINI, e, false, false, secrets).formatDisplayMessage(), 0);
        }
    }

    private static void extractParts(@Nullable JsonObject contentObj,
                                     StringBuilder textAcc,
                                     List<ToolCallRequest> toolCalls,
                                     boolean emitDelta,
                                     AiChatListener listener) {
        if (contentObj == null || !contentObj.has("parts") || !contentObj.get("parts").isJsonArray()) {
            return;
        }
        for (JsonElement partEl : contentObj.getAsJsonArray("parts")) {
            if (!partEl.isJsonObject()) continue;
            JsonObject part = partEl.getAsJsonObject();
            if (part.has("text") && part.get("text").isJsonPrimitive()) {
                String t = part.get("text").getAsString();
                if (!t.isEmpty()) {
                    textAcc.append(t);
                    if (emitDelta) {
                        listener.onDelta(t);
                    }
                }
            }
            if (part.has("functionCall") && part.get("functionCall").isJsonObject()) {
                JsonObject fc = part.getAsJsonObject("functionCall");
                String name = getString(fc, "name");
                JsonElement argsEl = fc.get("args");
                String args = argsEl != null ? argsEl.toString() : "{}";
                if (!name.isEmpty()) {
                    toolCalls.add(new ToolCallRequest("call_" + UUID.randomUUID().toString().substring(0, 8), name, args));
                }
            }
        }
    }

    public static JsonObject buildGenerateContentPayload(@NonNull AiChatRequest request,
                                                         double temperature,
                                                         int maxTokens) {
        return buildGenerateContentPayload(request, temperature, maxTokens,
                request.getReasoningEffortOverride() != null
                        ? request.getReasoningEffortOverride() : ReasoningEffort.DEFAULT);
    }

    public static JsonObject buildGenerateContentPayload(@NonNull AiChatRequest request,
                                                         double temperature,
                                                         int maxTokens,
                                                         @NonNull ReasoningEffort effort) {
        JsonObject root = new JsonObject();
        StringBuilder systemText = new StringBuilder();
        JsonArray contents = new JsonArray();

        for (ChatMessage msg : request.getMessages()) {
            if (msg.getStatus() == ChatMessage.Status.ERROR || msg.getStatus() == ChatMessage.Status.STREAMING) {
                continue;
            }
            if (msg.getRole() == ChatMessage.Role.SYSTEM) {
                if (systemText.length() > 0) systemText.append("\n\n");
                systemText.append(msg.getContent());
                continue;
            }
            JsonObject turn = new JsonObject();
            JsonArray parts = new JsonArray();

            if (msg.getRole() == ChatMessage.Role.USER) {
                if (msg.getContent().trim().isEmpty()) continue;
                turn.addProperty("role", "user");
                JsonObject p = new JsonObject();
                p.addProperty("text", msg.getContent());
                parts.add(p);
            } else if (msg.getRole() == ChatMessage.Role.ASSISTANT) {
                if (msg.getContent().isEmpty() && msg.getToolCalls().isEmpty()) {
                    continue;
                }
                turn.addProperty("role", "model");
                if (!msg.getContent().isEmpty()) {
                    JsonObject p = new JsonObject();
                    p.addProperty("text", msg.getContent());
                    parts.add(p);
                }
                for (ToolCallRequest tc : msg.getToolCalls()) {
                    JsonObject p = new JsonObject();
                    JsonObject fc = new JsonObject();
                    fc.addProperty("name", tc.getName());
                    try {
                        JsonElement args = JsonParser.parseString(tc.getArgumentsJson());
                        fc.add("args", args.isJsonObject() ? args : new JsonObject());
                    } catch (RuntimeException e) {
                        fc.add("args", new JsonObject());
                    }
                    p.add("functionCall", fc);
                    parts.add(p);
                }
            } else if (msg.getRole() == ChatMessage.Role.TOOL) {
                turn.addProperty("role", "user");
                JsonObject p = new JsonObject();
                JsonObject fr = new JsonObject();
                fr.addProperty("name", msg.getToolName() != null ? msg.getToolName() : "tool");
                JsonObject responseObj = new JsonObject();
                responseObj.addProperty("result", msg.getContent());
                fr.add("response", responseObj);
                p.add("functionResponse", fr);
                parts.add(p);
            }
            if (!parts.isEmpty()) {
                turn.add("parts", parts);
                contents.add(turn);
            }
        }

        if (systemText.length() > 0) {
            JsonObject sysObj = new JsonObject();
            JsonArray sysParts = new JsonArray();
            JsonObject sp = new JsonObject();
            sp.addProperty("text", systemText.toString());
            sysParts.add(sp);
            sysObj.add("parts", sysParts);
            root.add("systemInstruction", sysObj);
        }
        root.add("contents", contents);

        JsonObject genCfg = new JsonObject();
        genCfg.addProperty("temperature", temperature);
        genCfg.addProperty("maxOutputTokens", maxTokens);
        if (effort != ReasoningEffort.DEFAULT) {
            int budget = switch (effort) {
                case OFF -> 0;
                case LOW -> 1024;
                case MEDIUM -> 4096;
                case HIGH -> 8192;
                default -> -1;
            };
            if (budget >= 0) {
                JsonObject thinkingCfg = new JsonObject();
                thinkingCfg.addProperty("thinkingBudget", budget);
                genCfg.add("thinkingConfig", thinkingCfg);
            }
        }
        root.add("generationConfig", genCfg);

        if (!request.getTools().isEmpty()) {
            JsonArray decls = new JsonArray();
            for (AiToolDefinition def : request.getTools()) {
                JsonObject d = new JsonObject();
                d.addProperty("name", def.getName());
                d.addProperty("description", def.getDescription());
                try {
                    d.add("parameters", JsonParser.parseString(def.getParametersJsonSchema()));
                } catch (RuntimeException e) {
                    d.add("parameters", new JsonObject());
                }
                decls.add(d);
            }
            JsonObject toolWrapper = new JsonObject();
            toolWrapper.add("functionDeclarations", decls);
            JsonArray tools = new JsonArray();
            tools.add(toolWrapper);
            root.add("tools", tools);
        }
        return root;
    }

    public static List<String> parseGeminiModelIds(@Nullable String body) {
        if (body == null || body.trim().isEmpty()) return Collections.emptyList();
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (!parsed.isJsonObject()) return Collections.emptyList();
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("models") || !root.get("models").isJsonArray()) {
                return ProviderConnectionTester.parseModelIds(body);
            }
            List<String> ids = new ArrayList<>();
            for (JsonElement el : root.getAsJsonArray("models")) {
                if (!el.isJsonObject()) continue;
                JsonObject m = el.getAsJsonObject();
                if (m.has("supportedGenerationMethods") && m.get("supportedGenerationMethods").isJsonArray()) {
                    boolean supportsChat = false;
                    for (JsonElement method : m.getAsJsonArray("supportedGenerationMethods")) {
                        if (method.isJsonPrimitive() && "generateContent".equals(method.getAsString())) {
                            supportsChat = true;
                            break;
                        }
                    }
                    if (!supportsChat) continue;
                }
                String name = getString(m, "name");
                if (!name.isEmpty()) {
                    ids.add(normalizeModelId(name));
                }
            }
            return ids;
        } catch (RuntimeException e) {
            return Collections.emptyList();
        }
    }

    public static Request.Builder applyGoogleAuth(@NonNull Request.Builder builder,
                                                  @NonNull AiProviderConfig config,
                                                  @Nullable String credential,
                                                  @Nullable Map<String, String> customHeaders) {
        boolean oauth = config.getAuthMethod() == ProviderAuthMethod.OAUTH2_PKCE
                || config.getAuthType() == AuthType.BEARER_TOKEN;
        AuthType authType = oauth ? AuthType.BEARER_TOKEN : config.getAuthType();
        String headerName = oauth ? "Authorization"
                : (config.getAuthHeaderName().isEmpty() ? "x-goog-api-key" : config.getAuthHeaderName());
        AiHttpHeaders.apply(builder, authType, headerName, credential, customHeaders);
        if (oauth && !config.getGoogleCloudProject().isEmpty()) {
            builder.header("x-goog-user-project", config.getGoogleCloudProject());
        }
        return builder;
    }

    private static String resolveGenerateUrl(AiProviderConfig config, String modelId, boolean stream) {
        String action = stream ? "streamGenerateContent" : "generateContent";
        String path = config.getChatCompletionsPath();
        if (path.isEmpty()) {
            path = "v1beta/models/" + modelId + ":" + action;
        } else if (path.contains("{model}")) {
            path = path.replace("{model}", modelId);
            if (stream && path.contains(":generateContent")) {
                path = path.replace(":generateContent", ":streamGenerateContent");
            } else if (!stream && path.contains(":streamGenerateContent")) {
                path = path.replace(":streamGenerateContent", ":generateContent");
            }
        } else if (path.contains(":generateContent") || path.contains(":streamGenerateContent")) {
            path = "v1beta/models/" + modelId + ":" + action;
        }
        String url = EndpointValidator.resolveEndpointUrl(
                config.getBaseUrl(), path, config.isAllowLocalCleartext());
        if (stream && !url.contains("alt=sse")) {
            url += (url.contains("?") ? "&alt=sse" : "?alt=sse");
        }
        return url;
    }

    private static boolean isOpenAiCompatEndpoint(AiProviderConfig config) {
        String base = config.getBaseUrl().toLowerCase(java.util.Locale.ROOT);
        String chat = config.getChatCompletionsPath().toLowerCase(java.util.Locale.ROOT);
        return base.contains("/openai") || chat.equals("chat/completions") || chat.endsWith("/chat/completions");
    }

    private static String normalizeModelId(String raw) {
        return raw.startsWith("models/") ? raw.substring(7) : raw;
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
}
