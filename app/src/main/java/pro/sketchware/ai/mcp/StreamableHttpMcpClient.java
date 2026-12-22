package pro.sketchware.ai.mcp;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import pro.sketchware.ai.model.McpPromptInfo;
import pro.sketchware.ai.model.McpResourceInfo;
import pro.sketchware.ai.model.McpServerConfig;
import pro.sketchware.ai.model.McpToolExecutionResult;
import pro.sketchware.ai.model.McpToolInfo;
import pro.sketchware.ai.network.AiHttpHeaders;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.ai.security.LogRedactor;

/**
 * Streamable HTTP Model Context Protocol (MCP) JSON-RPC 2.0 client supporting
 * initialization, session tracking ({@code Mcp-Session-Id}), SSE & JSON responses,
 * tool/resource/prompt discovery, secret redaction, and mandatory approval enforcement.
 */
public final class StreamableHttpMcpClient {

    public static final String MCP_PROTOCOL_VERSION = "2025-03-26";
    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");
    private static final OkHttpClient BASE_CLIENT = new OkHttpClient();
    private static final int MAX_PAGES = 10;

    public static final class McpSession {
        public final McpServerConfig config;
        @Nullable
        public final String apiKey;
        @Nullable
        public final Map<String, String> customHeaders;
        @Nullable
        public final String sessionId;
        public final String serverImplementationName;
        public final String serverProtocolVersion;
        private volatile boolean connected;

        McpSession(@NonNull McpServerConfig config,
                   @Nullable String apiKey,
                   @Nullable Map<String, String> customHeaders,
                   @Nullable String sessionId,
                   @NonNull String serverImplementationName,
                   @NonNull String serverProtocolVersion) {
            this.config = config;
            this.apiKey = apiKey;
            this.customHeaders = customHeaders;
            this.sessionId = sessionId;
            this.serverImplementationName = serverImplementationName;
            this.serverProtocolVersion = serverProtocolVersion;
            this.connected = true;
        }

        public boolean isConnected() {
            return connected;
        }

        void markDisconnected() {
            this.connected = false;
        }
    }

    private static final class JsonRpcReply {
        @Nullable
        final String sessionIdHeader;
        final JsonObject rpcObject;

        JsonRpcReply(@Nullable String sessionIdHeader, @NonNull JsonObject rpcObject) {
            this.sessionIdHeader = sessionIdHeader;
            this.rpcObject = rpcObject;
        }
    }

    private final AtomicInteger idSeq = new AtomicInteger(1);

    @NonNull
    public McpSession connect(@NonNull McpServerConfig config,
                              @Nullable String apiKey,
                              @Nullable Map<String, String> customHeaders) throws IOException {
        McpServerRepository.validateServer(config, customHeaders);
        String url = EndpointValidator.validateBaseUrl(config.getServerUrl(), config.isAllowLocalCleartext());

        JsonObject clientInfo = new JsonObject();
        clientInfo.addProperty("name", "SketchwarePro-AiStudio");
        clientInfo.addProperty("version", "1.0.0");

        JsonObject params = new JsonObject();
        params.addProperty("protocolVersion", MCP_PROTOCOL_VERSION);
        params.add("capabilities", new JsonObject());
        params.add("clientInfo", clientInfo);

        JsonRpcReply reply = sendJsonRpcRequest(
                config, url, apiKey, customHeaders, null, "initialize", params);
        JsonObject result = extractResultObject(reply.rpcObject, AiHttpHeaders.collectSecrets(apiKey, customHeaders));

        String serverName = config.getName();
        if (result.has("serverInfo") && result.get("serverInfo").isJsonObject()) {
            JsonObject info = result.getAsJsonObject("serverInfo");
            if (info.has("name") && info.get("name").isJsonPrimitive()) {
                serverName = info.get("name").getAsString();
            }
        }
        String protocol = result.has("protocolVersion") && result.get("protocolVersion").isJsonPrimitive()
                ? result.get("protocolVersion").getAsString()
                : MCP_PROTOCOL_VERSION;

        McpSession session = new McpSession(
                config, apiKey, customHeaders, reply.sessionIdHeader, serverName, protocol);

        sendNotification(session, "notifications/initialized", null);
        return session;
    }

    public void disconnect(@NonNull McpSession session) {
        if (!session.isConnected()) {
            return;
        }
        session.markDisconnected();
        if (session.sessionId == null || session.sessionId.isEmpty()) {
            return;
        }
        try {
            String url = EndpointValidator.validateBaseUrl(
                    session.config.getServerUrl(), session.config.isAllowLocalCleartext());
            Request.Builder req = new Request.Builder()
                    .url(url)
                    .header("Mcp-Session-Id", session.sessionId)
                    .header("MCP-Protocol-Version", MCP_PROTOCOL_VERSION)
                    .delete();
            AiHttpHeaders.apply(req, session.config.getAuthType(), session.config.getAuthHeaderName(),
                    session.apiKey, session.customHeaders);
            try (Response ignored = buildHttpClient(session.config).newCall(req.build()).execute()) {
                // Best-effort session teardown per MCP Streamable HTTP spec.
            }
        } catch (Exception ignored) {
        }
    }

    @NonNull
    public List<McpToolInfo> listTools(@NonNull McpSession session) throws IOException {
        ensureConnected(session);
        List<McpToolInfo> out = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < MAX_PAGES; page++) {
            JsonObject params = new JsonObject();
            if (cursor != null) {
                params.addProperty("cursor", cursor);
            }
            JsonObject result = callMethod(session, "tools/list", params);
            if (result.has("tools") && result.get("tools").isJsonArray()) {
                for (JsonElement el : result.getAsJsonArray("tools")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject obj = el.getAsJsonObject();
                    String name = optString(obj, "name");
                    if (name.isEmpty()) continue;
                    String desc = optString(obj, "description");
                    String schema = obj.has("inputSchema") && obj.get("inputSchema").isJsonObject()
                            ? obj.getAsJsonObject("inputSchema").toString()
                            : "{\"type\":\"object\",\"properties\":{}}";
                    out.add(new McpToolInfo(
                            session.config.getId(),
                            session.config.getName(),
                            name,
                            desc,
                            schema
                    ));
                }
            }
            cursor = optString(result, "nextCursor");
            if (cursor.isEmpty()) break;
        }
        return out;
    }

    @NonNull
    public List<McpResourceInfo> listResources(@NonNull McpSession session) throws IOException {
        ensureConnected(session);
        List<McpResourceInfo> out = new ArrayList<>();
        JsonObject result = callMethod(session, "resources/list", new JsonObject());
        if (result.has("resources") && result.get("resources").isJsonArray()) {
            for (JsonElement el : result.getAsJsonArray("resources")) {
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                String uri = optString(obj, "uri");
                if (uri.isEmpty()) continue;
                out.add(new McpResourceInfo(
                        session.config.getId(),
                        uri,
                        optString(obj, "name").isEmpty() ? uri : optString(obj, "name"),
                        optString(obj, "description"),
                        optString(obj, "mimeType")
                ));
            }
        }
        return out;
    }

    @NonNull
    public String readResource(@NonNull McpSession session, @NonNull String uri) throws IOException {
        ensureConnected(session);
        JsonObject params = new JsonObject();
        params.addProperty("uri", uri);
        JsonObject result = callMethod(session, "resources/read", params);
        List<String> secrets = AiHttpHeaders.collectSecrets(session.apiKey, session.customHeaders);

        StringBuilder out = new StringBuilder();
        if (result.has("contents") && result.get("contents").isJsonArray()) {
            for (JsonElement el : result.getAsJsonArray("contents")) {
                if (!el.isJsonObject()) continue;
                JsonObject item = el.getAsJsonObject();
                String text = optString(item, "text");
                if (!text.isEmpty()) {
                    if (out.length() > 0) out.append("\n\n");
                    out.append(text);
                } else if (item.has("blob")) {
                    if (out.length() > 0) out.append('\n');
                    out.append("[binary blob for ").append(optString(item, "uri")).append(']');
                }
            }
        }
        String finalText = out.length() > 0 ? out.toString() : result.toString();
        return LogRedactor.redact(finalText, secrets);
    }

    @NonNull
    public List<McpPromptInfo> listPrompts(@NonNull McpSession session) throws IOException {
        ensureConnected(session);
        List<McpPromptInfo> out = new ArrayList<>();
        JsonObject result = callMethod(session, "prompts/list", new JsonObject());
        if (result.has("prompts") && result.get("prompts").isJsonArray()) {
            for (JsonElement el : result.getAsJsonArray("prompts")) {
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                String name = optString(obj, "name");
                if (name.isEmpty()) continue;
                List<String> argNames = new ArrayList<>();
                if (obj.has("arguments") && obj.get("arguments").isJsonArray()) {
                    for (JsonElement a : obj.getAsJsonArray("arguments")) {
                        if (a.isJsonObject()) {
                            String an = optString(a.getAsJsonObject(), "name");
                            if (!an.isEmpty()) argNames.add(an);
                        }
                    }
                }
                out.add(new McpPromptInfo(
                        session.config.getId(),
                        name,
                        optString(obj, "description"),
                        argNames
                ));
            }
        }
        return out;
    }

    @NonNull
    public String getPrompt(@NonNull McpSession session,
                            @NonNull String promptName,
                            @Nullable JsonObject arguments) throws IOException {
        ensureConnected(session);
        JsonObject params = new JsonObject();
        params.addProperty("name", promptName);
        if (arguments != null && arguments.size() > 0) {
            params.add("arguments", arguments);
        }
        JsonObject result = callMethod(session, "prompts/get", params);
        List<String> secrets = AiHttpHeaders.collectSecrets(session.apiKey, session.customHeaders);

        StringBuilder out = new StringBuilder();
        if (result.has("description") && result.get("description").isJsonPrimitive()) {
            out.append(result.get("description").getAsString()).append("\n\n");
        }
        if (result.has("messages") && result.get("messages").isJsonArray()) {
            for (JsonElement el : result.getAsJsonArray("messages")) {
                if (!el.isJsonObject()) continue;
                JsonObject msg = el.getAsJsonObject();
                String role = optString(msg, "role");
                out.append('[').append(role).append("]\n");
                if (msg.has("content")) {
                    JsonElement c = msg.get("content");
                    if (c.isJsonObject()) {
                        out.append(optString(c.getAsJsonObject(), "text")).append("\n\n");
                    } else if (c.isJsonPrimitive()) {
                        out.append(c.getAsString()).append("\n\n");
                    }
                }
            }
        }
        String resText = out.length() > 0 ? out.toString().trim() : result.toString();
        return LogRedactor.redact(resText, secrets);
    }

    @NonNull
    public McpToolExecutionResult callTool(@NonNull McpSession session,
                                           @NonNull String toolName,
                                           @Nullable JsonObject arguments,
                                           boolean explicitUserApprovalGranted) {
        if (!explicitUserApprovalGranted) {
            throw new SecurityException(
                    "Explicit user approval is required before executing remote MCP tool: " + toolName);
        }
        ensureConnected(session);
        long startNs = System.nanoTime();
        List<String> secrets = AiHttpHeaders.collectSecrets(session.apiKey, session.customHeaders);

        try {
            JsonObject params = new JsonObject();
            params.addProperty("name", toolName);
            params.add("arguments", arguments != null ? arguments : new JsonObject());

            JsonObject result = callMethod(session, "tools/call", params);
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            boolean isError = result.has("isError") && result.get("isError").isJsonPrimitive()
                    && result.get("isError").getAsBoolean();

            StringBuilder textOut = new StringBuilder();
            if (result.has("content") && result.get("content").isJsonArray()) {
                JsonArray content = result.getAsJsonArray("content");
                for (JsonElement el : content) {
                    if (!el.isJsonObject()) continue;
                    JsonObject item = el.getAsJsonObject();
                    String type = optString(item, "type");
                    if ("text".equals(type)) {
                        String text = optString(item, "text");
                        if (!text.isEmpty()) {
                            if (textOut.length() > 0) textOut.append('\n');
                            textOut.append(text);
                        }
                    } else if ("resource".equals(type) && item.has("resource") && item.get("resource").isJsonObject()) {
                        JsonObject res = item.getAsJsonObject("resource");
                        if (textOut.length() > 0) textOut.append('\n');
                        textOut.append(optString(res, "uri")).append('\n').append(optString(res, "text"));
                    } else {
                        if (textOut.length() > 0) textOut.append('\n');
                        textOut.append(item);
                    }
                }
            }
            String formatted = textOut.length() > 0 ? textOut.toString() : result.toString();
            return new McpToolExecutionResult(
                    true,
                    isError,
                    LogRedactor.redact(formatted, secrets),
                    LogRedactor.redact(result.toString(), secrets),
                    latencyMs
            );
        } catch (IOException e) {
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return new McpToolExecutionResult(
                    false,
                    true,
                    LogRedactor.redact(msg, secrets),
                    "",
                    latencyMs
            );
        }
    }

    private JsonObject callMethod(McpSession session, String method, @Nullable JsonObject params)
            throws IOException {
        String url = EndpointValidator.validateBaseUrl(
                session.config.getServerUrl(), session.config.isAllowLocalCleartext());
        JsonRpcReply reply = sendJsonRpcRequest(
                session.config,
                url,
                session.apiKey,
                session.customHeaders,
                session.sessionId,
                method,
                params
        );
        return extractResultObject(reply.rpcObject,
                AiHttpHeaders.collectSecrets(session.apiKey, session.customHeaders));
    }

    private void sendNotification(McpSession session, String method, @Nullable JsonObject params) {
        try {
            String url = EndpointValidator.validateBaseUrl(
                    session.config.getServerUrl(), session.config.isAllowLocalCleartext());
            JsonObject payload = new JsonObject();
            payload.addProperty("jsonrpc", "2.0");
            payload.addProperty("method", method);
            if (params != null) {
                payload.add("params", params);
            }
            Request.Builder builder = new Request.Builder()
                    .url(url)
                    .header("Accept", "application/json, text/event-stream")
                    .header("MCP-Protocol-Version", MCP_PROTOCOL_VERSION)
                    .post(RequestBody.create(payload.toString(), JSON_MEDIA));
            if (session.sessionId != null && !session.sessionId.isEmpty()) {
                builder.header("Mcp-Session-Id", session.sessionId);
            }
            AiHttpHeaders.apply(builder, session.config.getAuthType(), session.config.getAuthHeaderName(),
                    session.apiKey, session.customHeaders);
            try (Response ignored = buildHttpClient(session.config).newCall(builder.build()).execute()) {
            }
        } catch (Exception ignored) {
        }
    }

    private JsonRpcReply sendJsonRpcRequest(McpServerConfig config,
                                            String url,
                                            @Nullable String apiKey,
                                            @Nullable Map<String, String> customHeaders,
                                            @Nullable String sessionId,
                                            String method,
                                            @Nullable JsonObject params) throws IOException {
        int rpcId = idSeq.getAndIncrement();
        JsonObject payload = new JsonObject();
        payload.addProperty("jsonrpc", "2.0");
        payload.addProperty("id", rpcId);
        payload.addProperty("method", method);
        if (params != null) {
            payload.add("params", params);
        }

        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", MCP_PROTOCOL_VERSION)
                .post(RequestBody.create(payload.toString(), JSON_MEDIA));
        if (sessionId != null && !sessionId.isEmpty()) {
            builder.header("Mcp-Session-Id", sessionId);
        }
        AiHttpHeaders.apply(builder, config.getAuthType(), config.getAuthHeaderName(), apiKey, customHeaders);

        List<String> secrets = AiHttpHeaders.collectSecrets(apiKey, customHeaders);
        OkHttpClient client = buildHttpClient(config);

        try (Response response = client.newCall(builder.build()).execute()) {
            ResponseBody body = response.body();
            String rawBody = body != null ? body.string() : "";
            if (!response.isSuccessful()) {
                throw new IOException("HTTP " + response.code() + ": "
                        + AiHttpHeaders.extractErrorSummary(rawBody, secrets));
            }
            if (rawBody.trim().isEmpty()) {
                throw new IOException("MCP server returned empty response body for " + method);
            }

            String respSessionId = response.header("Mcp-Session-Id");
            String contentType = response.header("Content-Type", "");
            JsonObject rpcObj;
            if ((contentType != null && contentType.toLowerCase().contains("text/event-stream"))
                    || rawBody.trim().startsWith("data:") || rawBody.trim().startsWith("event:")) {
                rpcObj = extractRpcObjectFromSse(rawBody, rpcId);
            } else {
                JsonElement el = JsonParser.parseString(rawBody);
                if (!el.isJsonObject()) {
                    throw new IOException("Invalid JSON-RPC response format");
                }
                rpcObj = el.getAsJsonObject();
            }
            return new JsonRpcReply(respSessionId, rpcObj);
        }
    }

    private static JsonObject extractRpcObjectFromSse(String rawSse, int expectedId) throws IOException {
        JsonObject fallback = null;
        StringBuilder eventBuf = new StringBuilder();
        for (String line : rawSse.split("\\r?\\n", -1)) {
            if (line.isEmpty()) {
                if (eventBuf.length() > 0) {
                    JsonObject candidate = tryParseRpcCandidate(eventBuf.toString());
                    eventBuf.setLength(0);
                    if (candidate != null) {
                        if (matchesId(candidate, expectedId)) return candidate;
                        fallback = candidate;
                    }
                }
                continue;
            }
            if (line.startsWith("data:")) {
                if (eventBuf.length() > 0) eventBuf.append('\n');
                eventBuf.append(line.substring(5).trim());
            }
        }
        if (eventBuf.length() > 0) {
            JsonObject candidate = tryParseRpcCandidate(eventBuf.toString());
            if (candidate != null) {
                if (matchesId(candidate, expectedId)) return candidate;
                fallback = candidate;
            }
        }
        if (fallback != null) {
            return fallback;
        }
        throw new IOException("No valid JSON-RPC payload received in SSE MCP response");
    }

    @Nullable
    private static JsonObject tryParseRpcCandidate(String json) {
        if (json.trim().isEmpty() || "[DONE]".equals(json.trim())) return null;
        try {
            JsonElement el = JsonParser.parseString(json);
            if (!el.isJsonObject()) return null;
            JsonObject obj = el.getAsJsonObject();
            return (obj.has("result") || obj.has("error")) ? obj : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean matchesId(JsonObject obj, int expectedId) {
        return obj.has("id") && obj.get("id").isJsonPrimitive()
                && expectedId == obj.get("id").getAsInt();
    }

    private static JsonObject extractResultObject(JsonObject rpcObj, List<String> secrets)
            throws IOException {
        if (rpcObj.has("error") && rpcObj.get("error").isJsonObject()) {
            JsonObject err = rpcObj.getAsJsonObject("error");
            String msg = optString(err, "message");
            int code = err.has("code") && err.get("code").isJsonPrimitive() ? err.get("code").getAsInt() : -1;
            throw new IOException("MCP RPC error " + code + ": " + LogRedactor.redact(msg, secrets));
        }
        if (rpcObj.has("result") && rpcObj.get("result").isJsonObject()) {
            return rpcObj.getAsJsonObject("result");
        }
        return new JsonObject();
    }

    private static OkHttpClient buildHttpClient(McpServerConfig config) {
        int timeout = config.getTimeoutSeconds();
        return BASE_CLIENT.newBuilder()
                .connectTimeout(timeout, TimeUnit.SECONDS)
                .readTimeout(timeout, TimeUnit.SECONDS)
                .writeTimeout(timeout, TimeUnit.SECONDS)
                .build();
    }

    private static void ensureConnected(McpSession session) {
        if (!session.isConnected()) {
            throw new IllegalStateException("MCP server session is disconnected");
        }
    }

    private static String optString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull() || !obj.get(key).isJsonPrimitive()) {
            return "";
        }
        return obj.get(key).getAsString().trim();
    }
}
