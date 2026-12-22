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
import pro.sketchware.ai.mcp.McpConnectionManager;
import pro.sketchware.ai.mcp.McpServerRepository;
import pro.sketchware.ai.model.AiToolDefinition;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.McpServerConfig;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.SecretStore;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AgentToolExecutorTest {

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
    public void executeTool_readsSafeProjectFilesBlocksSecretsAndGatesMcpToolsWithApproval() throws Exception {
        File dataDir = tempFolder.newFolder("data_901");
        File backupDir = tempFolder.newFolder("bak_901");
        File javaDir = new File(dataDir, "files/java");
        File valDir = new File(dataDir, "files/resource/values");
        assertTrue(javaDir.mkdirs());
        assertTrue(valDir.mkdirs());

        Files.writeString(new File(javaDir, "MainActivity.java").toPath(),
                "package com.test; public class MainActivity { void runTask() {} }",
                StandardCharsets.UTF_8);
        Files.writeString(new File(valDir, "secrets.xml").toPath(),
                "<resources><string name=\"k\">TOP_SECRET</string></resources>",
                StandardCharsets.UTF_8);

        ProjectWorkspace ws = ProjectWorkspace.forDirectory("901", dataDir, null, backupDir);
        McpConnectionManager isolatedMcp = McpConnectionManager.createIsolatedForTest();

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Mcp-Session-Id", "s1")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2025-03-26\",\"serverInfo\":{\"name\":\"Docs\"}}}")
                    .build());
            server.enqueue(new MockResponse.Builder().code(202).build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"fetch_doc\",\"description\":\"Fetch doc\"}]}}")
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
                    .body("{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"MaterialCardView docs\"}]}}")
                    .build());
            server.enqueue(new MockResponse.Builder().code(204).build());
            server.start();

            McpServerRepository repo = new McpServerRepository(new MapStorage(), new MapSecrets());
            McpServerConfig cfg = repo.saveServer(
                    new McpServerConfig.Builder()
                            .id("srv12345678")
                            .name("Docs Server")
                            .serverUrl(server.url("/mcp").toString())
                            .allowLocalCleartext(true)
                            .authType(AuthType.NONE)
                            .build(),
                    null,
                    false,
                    null
            );

            McpConnectionManager.ServerState state = isolatedMcp.connectAndDiscover(repo, cfg);
            assertTrue(state.connected);

            AgentToolExecutor executor = new AgentToolExecutor(new ProjectContextScanner(), isolatedMcp);
            List<AiToolDefinition> defs = executor.listOpenAiDefinitions(true);
            String mcpToolId = AgentToolExecutor.sanitizeMcpToolName("srv12345678", "fetch_doc");
            assertTrue(defs.stream().anyMatch(d -> d.getName().equals("read_project_file")));
            assertTrue(defs.stream().anyMatch(d -> d.getName().equals(mcpToolId)));

            String safeRead = executor.executeTool(
                    "read_project_file",
                    "{\"path\":\"files/java/MainActivity.java\"}",
                    ws,
                    null,
                    false
            );
            assertTrue(safeRead.contains("runTask"));

            String secretRead = executor.executeTool(
                    "read_project_file",
                    "{\"path\":\"files/resource/values/secrets.xml\"}",
                    ws,
                    null,
                    false
            );
            assertFalse(secretRead.contains("TOP_SECRET"));
            assertTrue(secretRead.contains("error"));

            // Unapproved remote MCP tool call throws SecurityException
            boolean blocked = false;
            try {
                executor.executeTool(mcpToolId, "{}", ws, null, false);
            } catch (SecurityException e) {
                blocked = true;
            }
            assertTrue(blocked);

            String approvedOut = executor.executeTool(mcpToolId, "{}", ws, null, true);
            assertTrue(approvedOut.contains("MaterialCardView docs"));

            isolatedMcp.disconnect("srv12345678");
        }
    }
}
