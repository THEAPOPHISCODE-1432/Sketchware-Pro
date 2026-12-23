package pro.sketchware.ai.tools;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import pro.sketchware.ai.build.PreBuildValidator;
import pro.sketchware.ai.debug.LogDiagnosticAnalyzer;
import pro.sketchware.ai.mcp.McpConnectionManager;
import pro.sketchware.ai.mcp.McpServerRepository;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.model.AiToolDefinition;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.McpServerConfig;
import pro.sketchware.ai.model.ToolCallRequest;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.SecretStore;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AgentToolLoopCoordinatorTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static final class MapStorage implements AiProviderRepository.ConfigStorage {
        final Map<String, String> map = new HashMap<>();

        @Override
        public String readString(String key) {
            return map.get(key);
        }

        @Override
        public void writeString(String key, String value) {
            map.put(key, value);
        }
    }

    private static final class MapSecrets implements SecretStore {
        final Map<String, String> map = new HashMap<>();

        @Override
        public void putSecret(String key, String value) {
            map.put(key, value);
        }

        @Override
        public String getSecret(String key) {
            return map.get(key);
        }

        @Override
        public boolean containsSecret(String key) {
            return map.containsKey(key);
        }

        @Override
        public void removeSecret(String key) {
            map.remove(key);
        }

        @Override
        public void removeSecretsByPrefix(String prefix) {
            map.keySet().removeIf(k -> k.startsWith(prefix));
        }
    }

    @Test
    public void evaluatesSafeAndApprovalGatedToolsInSameBatch() throws Exception {
        File dataDir = tempFolder.newFolder("data_910");
        File bakDir = tempFolder.newFolder("bak_910");
        File javaDir = new File(dataDir, "files/java");
        assertTrue(javaDir.mkdirs());
        Files.writeString(new File(javaDir, "MainActivity.java").toPath(),
                "package com.demo; public class MainActivity {}\n", StandardCharsets.UTF_8);

        ProjectWorkspace ws = ProjectWorkspace.forDirectory("910", dataDir, null, bakDir);
        McpConnectionManager isolatedMcp = McpConnectionManager.createIsolatedForTest();

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Mcp-Session-Id", "s910")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2025-03-26\",\"serverInfo\":{\"name\":\"RemoteDocs\"}}}")
                    .build());
            server.enqueue(new MockResponse.Builder().code(202).build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"query_docs\",\"description\":\"Query Android docs\"}]}}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"resources\":[]}}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":4,\"result\":{\"prompts\":[]}}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"ViewBinding guide content\"}]}}")
                    .build());
            server.enqueue(new MockResponse.Builder().code(204).build());
            server.start();

            McpServerRepository repo = new McpServerRepository(new MapStorage(), new MapSecrets());
            McpServerConfig cfg = repo.saveServer(
                    new McpServerConfig.Builder()
                            .id("srv910abcd")
                            .name("Docs Server")
                            .serverUrl(server.url("/mcp").toString())
                            .allowLocalCleartext(true)
                            .authType(AuthType.NONE)
                            .build(),
                    null, false, null
            );
            assertTrue(isolatedMcp.connectAndDiscover(repo, cfg).connected);

            ProjectContextScanner scanner = new ProjectContextScanner();
            AgentToolExecutor exec = new AgentToolExecutor(
                    scanner, isolatedMcp, new PreBuildValidator(scanner),
                    new LogDiagnosticAnalyzer(scanner, new PreBuildValidator(scanner)),
                    scId -> ""
            );
            AgentToolLoopCoordinator coordinator = new AgentToolLoopCoordinator(exec, isolatedMcp);

            List<AiToolDefinition> defs = coordinator.collectAvailableTools(true, "910");
            String mcpToolName = AgentToolExecutor.sanitizeMcpToolName("srv910abcd", "query_docs");
            assertTrue(defs.stream().anyMatch(d -> d.getName().equals("validate_project")));
            assertTrue(defs.stream().anyMatch(d -> d.getName().equals(mcpToolName)));
            assertTrue(coordinator.collectAvailableTools(false, "910").isEmpty());

            List<ToolCallRequest> mixedBatch = List.of(
                    new ToolCallRequest("call_local", "validate_project", "{}"),
                    new ToolCallRequest("call_mcp", mcpToolName, "{\"topic\":\"viewbinding\"}")
            );

            AgentToolLoopCoordinator.BatchEvaluation eval = coordinator.evaluateBatch(mixedBatch);
            assertEquals(1, eval.safeCalls.size());
            assertEquals(1, eval.approvalRequiredCalls.size());
            assertTrue(eval.requiresUserApproval());

            // Declined remote MCP call -> local runs, MCP is blocked safely
            AgentToolLoopCoordinator.ExecutionBatchResult declined = coordinator.executeBatchWithDecisions(
                    mixedBatch, ws, null, Map.of("call_mcp", false));
            assertEquals(2, declined.toolResultMessages.size());
            assertEquals(ChatMessage.Role.TOOL, declined.toolResultMessages.get(0).getRole());
            assertTrue(declined.toolResultMessages.get(0).getContent().contains("\"passed\":true"));
            assertTrue(declined.toolResultMessages.get(1).getContent().contains("User declined"));

            // Approved remote MCP call -> executes on MockWebServer
            AgentToolLoopCoordinator.ExecutionBatchResult approved = coordinator.executeBatchWithDecisions(
                    mixedBatch, ws, null, Map.of("call_mcp", true));
            assertTrue(approved.toolResultMessages.get(1).getContent().contains("ViewBinding guide content"));

            isolatedMcp.disconnect("srv910abcd");
        }
    }

    @Test
    public void allAiStudioSectionsAreMarkedImplemented() {
        assertEquals(10, AiStudioSection.values().length);
        assertFalse(AiStudioSection.visibleTabs().contains(AiStudioSection.MCP_SERVERS));
        assertTrue(AiStudioSection.visibleTabs().contains(AiStudioSection.AGENTS));
        for (AiStudioSection section : AiStudioSection.values()) {
            assertTrue("Expected implemented section: " + section.name(), section.isImplementedNow());
            assertFalse(section.getKey().isEmpty());
        }
    }
}
