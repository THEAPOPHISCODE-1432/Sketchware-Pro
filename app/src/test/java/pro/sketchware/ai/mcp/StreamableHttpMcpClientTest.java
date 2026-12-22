package pro.sketchware.ai.mcp;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.McpPromptInfo;
import pro.sketchware.ai.model.McpResourceInfo;
import pro.sketchware.ai.model.McpServerConfig;
import pro.sketchware.ai.model.McpToolExecutionResult;
import pro.sketchware.ai.model.McpToolInfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class StreamableHttpMcpClientTest {

    @Test
    public void connectDiscoverExecuteAndDisconnect_handlesJsonAndSseWithApprovalEnforcement() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            // 1. initialize (returns Mcp-Session-Id header)
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Mcp-Session-Id", "sess-abc-123")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2025-03-26\",\"serverInfo\":{\"name\":\"AndroidToolServer\"}}}")
                    .build());
            // 2. notifications/initialized
            server.enqueue(new MockResponse.Builder().code(202).build());
            // 3. tools/list via SSE stream
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .body("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"lookup_sdk\",\"description\":\"Lookup API level\",\"inputSchema\":{\"type\":\"object\",\"properties\":{\"api\":{\"type\":\"integer\"}}}}]}}\n\n")
                    .build());
            // 4. resources/list
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"resources\":[{\"uri\":\"docs://m3/cards\",\"name\":\"Material 3 Cards\",\"mimeType\":\"text/markdown\"}]}}")
                    .build());
            // 5. resources/read
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":4,\"result\":{\"contents\":[{\"uri\":\"docs://m3/cards\",\"text\":\"# Card Guidelines\"}]}}")
                    .build());
            // 6. prompts/list
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{\"prompts\":[{\"name\":\"review_manifest\",\"description\":\"Audit AndroidManifest\",\"arguments\":[{\"name\":\"targetSdk\"}]}]}}")
                    .build());
            // 7. prompts/get
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":6,\"result\":{\"description\":\"Manifest audit\",\"messages\":[{\"role\":\"user\",\"content\":{\"text\":\"Check exported flags\"}}]}}")
                    .build());
            // 8. tools/call (approved)
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"isError\":false,\"content\":[{\"type\":\"text\",\"text\":\"API 34 uses NotificationManagerCompat\"}]}}")
                    .build());
            // 9. DELETE session on disconnect
            server.enqueue(new MockResponse.Builder().code(204).build());

            server.start();

            McpServerConfig cfg = new McpServerConfig.Builder()
                    .name("Test MCP")
                    .serverUrl(server.url("/mcp").toString())
                    .allowLocalCleartext(true)
                    .authType(AuthType.BEARER_TOKEN)
                    .build();

            StreamableHttpMcpClient client = new StreamableHttpMcpClient();
            StreamableHttpMcpClient.McpSession session = client.connect(
                    cfg, "mcp-bearer-secret-999", Map.of("X-Org", "swpro"));

            assertTrue(session.isConnected());
            assertEquals("sess-abc-123", session.sessionId);
            assertEquals("AndroidToolServer", session.serverImplementationName);

            List<McpToolInfo> tools = client.listTools(session);
            assertEquals(1, tools.size());
            assertEquals("lookup_sdk", tools.get(0).getName());

            List<McpResourceInfo> resources = client.listResources(session);
            assertEquals(1, resources.size());
            assertEquals("# Card Guidelines", client.readResource(session, "docs://m3/cards"));

            List<McpPromptInfo> prompts = client.listPrompts(session);
            assertEquals(1, prompts.size());
            assertEquals(List.of("targetSdk"), prompts.get(0).getArgumentNames());
            assertTrue(client.getPrompt(session, "review_manifest", null).contains("Check exported flags"));

            // Unapproved tool execution must fail BEFORE touching network
            boolean rejectedUnapproved = false;
            try {
                client.callTool(session, "lookup_sdk", new JsonObject(), false);
            } catch (SecurityException e) {
                rejectedUnapproved = true;
            }
            assertTrue(rejectedUnapproved);

            JsonObject args = new JsonObject();
            args.addProperty("api", 34);
            McpToolExecutionResult callRes = client.callTool(session, "lookup_sdk", args, true);
            assertTrue(callRes.isOverallSuccess());
            assertEquals("API 34 uses NotificationManagerCompat", callRes.getTextOutput());

            client.disconnect(session);
            assertFalse(session.isConnected());

            RecordedRequest initReq = server.takeRequest(2, TimeUnit.SECONDS);
            assertNotNull(initReq);
            assertEquals("Bearer mcp-bearer-secret-999", initReq.getHeaders().get("Authorization"));
            assertEquals("swpro", initReq.getHeaders().get("X-Org"));

            RecordedRequest notifReq = server.takeRequest(2, TimeUnit.SECONDS);
            assertNotNull(notifReq);
            assertEquals("sess-abc-123", notifReq.getHeaders().get("Mcp-Session-Id"));
        }
    }

    @Test
    public void callTool_redactsSecretsOnServerHttpError() throws Exception {
        String token = "mcp-top-secret-token-777";
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2025-03-26\",\"serverInfo\":{\"name\":\"Srv\"}}}")
                    .build());
            server.enqueue(new MockResponse.Builder().code(202).build());
            server.enqueue(new MockResponse.Builder()
                    .code(500)
                    .body("{\"error\":{\"message\":\"Bad secret " + token + "\"}}")
                    .build());
            server.start();

            McpServerConfig cfg = new McpServerConfig.Builder()
                    .name("Err MCP")
                    .serverUrl(server.url("/mcp").toString())
                    .allowLocalCleartext(true)
                    .authType(AuthType.BEARER_TOKEN)
                    .build();

            StreamableHttpMcpClient client = new StreamableHttpMcpClient();
            StreamableHttpMcpClient.McpSession session = client.connect(cfg, token, null);
            McpToolExecutionResult res = client.callTool(session, "boom", new JsonObject(), true);

            assertFalse(res.isOverallSuccess());
            assertFalse(res.getTextOutput().contains(token));
            assertTrue(res.getTextOutput().contains("[REDACTED]"));
        }
    }
}
