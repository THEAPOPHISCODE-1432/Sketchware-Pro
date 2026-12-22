package pro.sketchware.ai.mcp;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import pro.sketchware.ai.model.McpPromptInfo;
import pro.sketchware.ai.model.McpResourceInfo;
import pro.sketchware.ai.model.McpServerConfig;
import pro.sketchware.ai.model.McpToolExecutionResult;
import pro.sketchware.ai.model.McpToolInfo;

/**
 * Coordinates live MCP client sessions, cached capabilities (tools/resources/prompts),
 * and explicit user-approved tool execution across AI Studio.
 */
public final class McpConnectionManager {

    public static final class ServerState {
        public final McpServerConfig config;
        public final boolean connected;
        @Nullable
        public final String sessionId;
        public final String serverImplName;
        public final List<McpToolInfo> tools;
        public final List<McpResourceInfo> resources;
        public final List<McpPromptInfo> prompts;
        @Nullable
        public final String lastError;

        public ServerState(@NonNull McpServerConfig config,
                           boolean connected,
                           @Nullable String sessionId,
                           @NonNull String serverImplName,
                           @NonNull List<McpToolInfo> tools,
                           @NonNull List<McpResourceInfo> resources,
                           @NonNull List<McpPromptInfo> prompts,
                           @Nullable String lastError) {
            this.config = config;
            this.connected = connected;
            this.sessionId = sessionId;
            this.serverImplName = serverImplName;
            this.tools = Collections.unmodifiableList(new ArrayList<>(tools));
            this.resources = Collections.unmodifiableList(new ArrayList<>(resources));
            this.prompts = Collections.unmodifiableList(new ArrayList<>(prompts));
            this.lastError = lastError;
        }
    }

    private static final McpConnectionManager INSTANCE = new McpConnectionManager();

    private final StreamableHttpMcpClient client = new StreamableHttpMcpClient();
    private final Map<String, StreamableHttpMcpClient.McpSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, ServerState> states = new ConcurrentHashMap<>();

    private McpConnectionManager() {
    }

    @NonNull
    public static McpConnectionManager createIsolatedForTest() {
        return new McpConnectionManager();
    }

    @NonNull
    public static McpConnectionManager getInstance() {
        return INSTANCE;
    }

    @NonNull
    public ServerState connectAndDiscover(@NonNull McpServerRepository repository,
                                            @NonNull McpServerConfig config) {
        disconnect(config.getId());
        String apiKey = repository.getApiKey(config.getId());
        Map<String, String> headers = repository.getCustomHeaders(config);

        try {
            StreamableHttpMcpClient.McpSession session = client.connect(config, apiKey, headers);
            List<McpToolInfo> tools = safeListTools(session);
            List<McpResourceInfo> resources = safeListResources(session);
            List<McpPromptInfo> prompts = safeListPrompts(session);

            sessions.put(config.getId(), session);
            ServerState state = new ServerState(
                    config,
                    true,
                    session.sessionId,
                    session.serverImplementationName,
                    tools,
                    resources,
                    prompts,
                    null
            );
            states.put(config.getId(), state);
            return state;
        } catch (Exception e) {
            String err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            ServerState failed = new ServerState(
                    config, false, null, config.getName(),
                    List.of(), List.of(), List.of(), err
            );
            states.put(config.getId(), failed);
            return failed;
        }
    }

    public void disconnect(@NonNull String serverId) {
        StreamableHttpMcpClient.McpSession existing = sessions.remove(serverId);
        if (existing != null) {
            client.disconnect(existing);
        }
        ServerState prev = states.get(serverId);
        if (prev != null) {
            states.put(serverId, new ServerState(
                    prev.config, false, null, prev.serverImplName,
                    List.of(), List.of(), List.of(), null
            ));
        }
    }

    @Nullable
    public ServerState getState(@NonNull String serverId) {
        return states.get(serverId);
    }

    @NonNull
    public List<McpToolInfo> listAllConnectedTools() {
        List<McpToolInfo> all = new ArrayList<>();
        for (ServerState state : states.values()) {
            if (state.connected && state.config.isEnabled()) {
                all.addAll(state.tools);
            }
        }
        return all;
    }

    @NonNull
    public McpToolExecutionResult executeToolWithApproval(@NonNull String serverId,
                                                          @NonNull String toolName,
                                                          @Nullable JsonObject arguments,
                                                          boolean explicitApprovalGranted) {
        if (!explicitApprovalGranted) {
            throw new SecurityException(
                    "Explicit user approval is required before executing remote MCP tool: " + toolName);
        }
        StreamableHttpMcpClient.McpSession session = sessions.get(serverId);
        if (session == null || !session.isConnected()) {
            return new McpToolExecutionResult(false, true, "MCP server is not connected", "", 0L);
        }
        return client.callTool(session, toolName, arguments, true);
    }

    @NonNull
    public String readResource(@NonNull String serverId, @NonNull String uri) throws IOException {
        StreamableHttpMcpClient.McpSession session = sessions.get(serverId);
        if (session == null || !session.isConnected()) {
            throw new IllegalStateException("MCP server is not connected");
        }
        return client.readResource(session, uri);
    }

    @NonNull
    public String getPrompt(@NonNull String serverId,
                            @NonNull String promptName,
                            @Nullable JsonObject arguments) throws IOException {
        StreamableHttpMcpClient.McpSession session = sessions.get(serverId);
        if (session == null || !session.isConnected()) {
            throw new IllegalStateException("MCP server is not connected");
        }
        return client.getPrompt(session, promptName, arguments);
    }

    private List<McpToolInfo> safeListTools(StreamableHttpMcpClient.McpSession session) {
        try {
            return client.listTools(session);
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<McpResourceInfo> safeListResources(StreamableHttpMcpClient.McpSession session) {
        try {
            return client.listResources(session);
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<McpPromptInfo> safeListPrompts(StreamableHttpMcpClient.McpSession session) {
        try {
            return client.listPrompts(session);
        } catch (Exception e) {
            return List.of();
        }
    }
}
